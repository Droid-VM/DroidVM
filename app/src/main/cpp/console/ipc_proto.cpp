#include "ipc_proto.h"
#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <unistd.h>
#include <sys/stat.h>
#include <climits>
#include <endian.h>
#include <sys/socket.h>
#include <sys/random.h>
#include <netinet/in.h>
#include <arpa/inet.h>

/*
 * Discovery files live in the app's private data directory.
 *
 * "/data/data/<pkg>" is only correct for the owner user: in a work profile or
 * any other secondary user the real directory is "/data/user/<userId>/<pkg>",
 * and /data/data inside this process' mount namespace need not contain the
 * package at all. The console runs from the APK shell, usually under su, so it
 * cannot ask the framework. The app therefore passes the directory it resolved
 * from Context.getDataDir() in DROIDVM_DATA_DIR; the literal below stays as the
 * fallback for a manually started binary, where the owner user still holds.
 */
#define DROIDVM_DATA_PATH_DEFAULT "/data/data/cn.classfun.droidvm"

static bool dir_usable(const std::string &dir) {
    if (dir.empty()) return false;
    // The directory this binary lives in is <data>/bin; a real install also has
    // <data>/usr (the extracted prebuilts) or <data>/files next to it.
    struct stat st {};
    return stat((dir + "/usr").c_str(), &st) == 0 || stat((dir + "/files").c_str(), &st) == 0 ||
           stat((dir + "/run").c_str(), &st) == 0;
}

/*
 * <data> derived from where this executable actually lives: <data>/bin/droidvm.
 * Works for any user without asking the app, so a caller that forgets to pass
 * DROIDVM_DATA_DIR (a terminal session, a manual run) still finds run/.
 */
static std::string data_path_from_exe() {
    char buf[PATH_MAX] = {};
    auto n = readlink("/proc/self/exe", buf, sizeof(buf) - 1);
    if (n <= 0) return {};
    std::string exe(buf, static_cast<size_t>(n));
    auto bin = exe.rfind('/');
    if (bin == std::string::npos) return {};
    if (exe.substr(bin + 1) != "droidvm") return {};
    auto data = exe.rfind('/', bin - 1);
    if (data == std::string::npos) return {};
    auto dir = exe.substr(0, data);
    return dir_usable(dir) ? dir : std::string {};
}

static std::string data_path_resolve() {
    if (const char *env = getenv("DROIDVM_DATA_DIR"); env && env[0])
        return env;
    if (auto from_exe = data_path_from_exe(); !from_exe.empty())
        return from_exe;
    return DROIDVM_DATA_PATH_DEFAULT;
}

static const std::string &data_path() {
    static std::string cache = [] {
        auto p = data_path_resolve();
        // Tolerate a trailing slash so the joined paths never contain "//".
        while (p.size() > 1 && p.back() == '/')
            p.pop_back();
        return p;
    }();
    return cache;
}

#define DROIDVM_RUN_PATH       "/run"
#define DROIDVM_TOKEN_FILE     "/droidvmd-token.txt"
#define DROIDVM_PORT_FILE      "/droidvmd-port.txt"

void IPCClient::read_exact(void *buf, size_t n) {
    auto *p = static_cast<uint8_t *>(buf);
    size_t remaining = n;
    while (remaining > 0) {
        auto r = read(fd, p, remaining);
        if (r < 0) {
            if (errno == EINTR) continue;
            throw std::runtime_error(std::format("read error: {}", strerror(errno)));
        }
        if (r == 0)
            throw std::runtime_error("read EOF");
        p += r;
        remaining -= r;
    }
}

void IPCClient::write_exact(const void *buf, size_t n) {
    auto *p = static_cast<const uint8_t *>(buf);
    size_t remaining = n;
    while (remaining > 0) {
        auto w = write(fd, p, remaining);
        if (w < 0) {
            if (errno == EINTR) continue;
            throw std::runtime_error(std::format("write error: {}", strerror(errno)));
        }
        if (w == 0)
            throw std::runtime_error("write EOF");
        p += w;
        remaining -= w;
    }
}

Json::Value IPCClient::recv_packet() {
    ipc_packet_header hdr{};
    read_exact(&hdr, sizeof(hdr));
    uint32_t len = droidvm::wire::payload_size(&hdr);
    std::string data(len, 0);
    read_exact(data.data(), len);
    return parse_json(data);
}

void IPCClient::send_packet(const std::string &json) {
    const auto frame = droidvm::wire::frame(json);
    write_exact(frame.data(), frame.size());
}

void IPCClient::send_packet(const Json::Value &json) {
    send_packet(json_to_string(json, false));
}

std::string IPCClient::generate_uuid() {
    FILE *f = fopen("/proc/sys/kernel/random/uuid", "r");
    if (f) {
        char buf[48] = {};
        if (fgets(buf, sizeof(buf), f)) {
            fclose(f);
            size_t len = strlen(buf);
            while (len > 0 && (buf[len - 1] == '\n' || buf[len - 1] == '\r'))
                buf[--len] = '\0';
            if (len == 36) return {buf};
        } else {
            fclose(f);
        }
    }
    uint8_t bytes[16];
    auto ret = getrandom(bytes, sizeof(bytes), 0);
    if (ret < 0)
        throw std::runtime_error(std::format("getrandom failed: {}", strerror(errno)));
    if (ret != sizeof(bytes))
        throw std::runtime_error(std::format("getrandom returned unexpected byte count: {}", ret));
    bytes[6] = (bytes[6] & 0x0F) | 0x40; // version 4
    bytes[8] = (bytes[8] & 0x3F) | 0x80; // variant 1
    return std::format(
        "{:02x}{:02x}{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}"
        "-{:02x}{:02x}-{:02x}{:02x}{:02x}{:02x}{:02x}{:02x}",
        bytes[0], bytes[1], bytes[2], bytes[3],
        bytes[4], bytes[5], bytes[6], bytes[7],
        bytes[8], bytes[9], bytes[10], bytes[11],
        bytes[12], bytes[13], bytes[14], bytes[15]
    );
}

std::string IPCClient::read_token() {
    const auto path = data_path() + DROIDVM_RUN_PATH + DROIDVM_TOKEN_FILE;
    FILE *f = fopen(path.c_str(), "r");
    if (!f) {
        fprintf(stderr, "Failed to read token file: %s\n", path.c_str());
        exit(1);
    }
    char buf[64] = {};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    while (n > 0 && isspace(buf[n - 1]))
        buf[--n] = 0;
    return {buf};
}

bool IPCClient::authenticate() {
    try {
        Json::Value req;
        req["command"] = "auth";
        req["token"] = read_token();
        send_request(req);
        return true;
    } catch (const std::exception &e) {
        fprintf(stderr, "Authentication error: %s\n", e.what());
        return false;
    }
}

int IPCClient::read_port() {
    const auto path = data_path() + DROIDVM_RUN_PATH + DROIDVM_PORT_FILE;
    FILE *f = fopen(path.c_str(), "r");
    if (!f) {
        fprintf(stderr, "Failed to read port file: %s\n", path.c_str());
        exit(1);
    }
    char buf[16] = {};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    while (n > 0 && isspace(buf[n - 1]))
        buf[--n] = 0;
    int port = std::stoi(buf);
    if (port <= 0 || port > 65535) {
        fprintf(stderr, "Invalid port in port file: %s\n", buf);
        exit(1);
    }
    return port;
}

IPCClient::IPCClient() {
    connect_port(read_port());
    authenticate();
}

IPCClient::IPCClient(int port, const std::string& token) {
    connect_port(port);
    try {
        Json::Value request;
        request["command"] = "auth";
        request["token"] = token;
        send_request(request);
    } catch (...) {
        close(fd);
        fd = -1;
        throw;
    }
}

void IPCClient::connect_port(int port) {
    if (port <= 0 || port > 65535) throw std::runtime_error("invalid IPC port");
    if ((fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0)) < 0)
        throw std::runtime_error(std::format("socket error: {}", strerror(errno)));
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(fd, (sockaddr *) &addr, sizeof(addr)) < 0) {
        close(fd);
        throw std::runtime_error(std::format("connect error: {}", strerror(errno)));
    }
}

std::string IPCClient::json_to_string(const Json::Value &val, bool pretty) {
    return droidvm::wire::stringify(val, pretty);
}

Json::Value IPCClient::parse_json(const std::string &str) {
    return droidvm::wire::parse(str);
}

IPCClient::~IPCClient() {
    if (fd >= 0) {
        close(fd);
        fd = -1;
    }
}

Json::Value IPCClient::wait_for_request(const std::string &request_id) {
    auto check = [&](const auto &msg) {
        if (msg.get("type", "").asString() != "response") return false;
        if (msg.get("request_id", "").asString() != request_id) return false;
        return true;
    };
    while (true) {
        for (auto iter = messages.begin(); iter != messages.end(); ++iter) {
            if (!check(*iter)) continue;
            Json::Value result = std::move(*iter);
            messages.erase(iter);
            return result;
        }
        wait_for_message();
    }
}

void IPCClient::wait_for_message() {
    auto msg = recv_packet();
    messages.push_back(msg);
}

Json::Value IPCClient::send_request(const Json::Value &req) {
    std::string request_id;
    Json::Value full_req = req;
    full_req["type"] = "request";
    if (!full_req.isMember("request_id")) {
        request_id = generate_uuid();
        full_req["request_id"] = request_id;
    } else {
        request_id = full_req["request_id"].asString();
    }
    send_packet(full_req);
    auto ret = wait_for_request(request_id);
    check_success(ret);
    return ret;
}

void IPCClient::check_success(const Json::Value &resp) {
    bool success = resp.get("success", false).asBool();
    if (!success) {
        auto err = resp.get("message", "unknown").asString();
        throw std::runtime_error(std::format("Error: {}", err));
    }
}

std::shared_ptr<IPCClient> IPCClient::get() {
    static std::shared_ptr<IPCClient> instance = nullptr;
    if (!instance)
        instance = std::make_shared<IPCClient>();
    return instance;
}

static inline int hex_val(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    return -1;
}

std::string url_decode_all(const std::string &src) {
    std::string out;
    out.reserve(src.size() / 3);
    for (size_t i = 0; i < src.size();) {
        if (src[i] == '%' && i + 2 < src.size()) {
            int hi = hex_val(src[i + 1]);
            int lo = hex_val(src[i + 2]);
            if (hi >= 0 && lo >= 0) {
                out += static_cast<char>((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out += src[i++];
    }
    return out;
}
