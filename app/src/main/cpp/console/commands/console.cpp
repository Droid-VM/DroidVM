#include "../command.h"
#include "../ipc_proto.h"
#include <fcntl.h>
#include <cstdlib>
#include <unistd.h>
#include <termios.h>
#include <poll.h>

class ConsoleCommand : public Command {
public:
    [[nodiscard]] const char *name() const override { return "console"; }

    [[nodiscard]] const char *
    description() const override { return "List or attach to VM console stream"; }

    [[nodiscard]] const char *usage() const override { return "[--raw] <vm_id> [stream]"; }

    [[nodiscard]] int min_args() const override { return 1; }

    int run(int argc, char *argv[]) override;

private:
    static void console_list(const std::string &vm);

    void console_attach(bool is_raw, const std::string &vm, const std::string &stream_name);

    void process_event(const Json::Value &data);

    void iter_events();

    void drain_events();

    // The guest's output is read from the history, at our own pace: the events only tell that
    // there is more. The daemon drops a client that does not keep up with those, and then the
    // history goes on where it was left.
    void reattach();

    std::string vm_id, stream;
    // Said once everything the guest wrote before has been shown.
    std::vector<std::string> notices;
    bool output = false;
    bool running = false;
    bool rebooting = false;
};

void ConsoleCommand::console_list(const std::string &vm) {
    auto ipc = IPCClient::get();
    auto vm_id = resolve_vm_id(vm);
    Json::Value req;
    req["command"] = "vm_console_list";
    req["vm_id"] = vm_id;
    auto resp = ipc->send_request(req);
    Json::Value data = resp.get("data", Json::Value::null);
    if (data.isNull() || !data.isArray() || data.empty()) {
        printf("No console streams available for VM %s.\n", vm_id.c_str());
        return;
    }
    printf("Available console streams for VM %s:\n", vm_id.c_str());
    for (const auto &n: data)
        printf("  %s\n", n.asCString());
}

static void clear_read_buffer(int fd) {
    char buff[64];
    int fl = fcntl(fd, F_GETFL);
    if (fl >= 0) fcntl(fd, F_SETFL, fl | O_NONBLOCK);
    while (true) {
        auto ret = read(fd, buff, sizeof(buff));
        if (ret <= 0) break;
    }
    if (fl >= 0) fcntl(fd, F_SETFL, fl);
}

void ConsoleCommand::process_event(const Json::Value &data) {
    if (!data.isObject()) return;
    auto event = data.get("event", "").asString();
    if (data.get("vm_id", "").asString() != vm_id) return;
    if (event == "output") {
        if (data.get("stream", "").asString() == stream) output = true;
    } else if (event == "rebooting") {
        // Guest-initiated reboot: the daemon tears down crosvm and relaunches it
        // reusing the same console streams. Stay attached so the new boot's output
        // streams in seamlessly instead of dropping the terminal.
        rebooting = true;
        notices.emplace_back("VM rebooting...");
    } else if (event == "exited") {
        // The only authoritative terminal signal. Every non-reboot end path fires
        // "exited" (with the real code); a bare "stopped" state during reboot does not.
        notices.push_back(std::format("VM exited (code {}).", data.get("exit_code", -1).asInt()));
        running = false;
    } else if (event == "state") {
        auto state = data.get("state", "").asString();
        // A "stopped" state event arrives during reboot too, so it is NOT terminal
        // on its own - we wait for "exited". Just clear the reboot notice once back up.
        if (state == "running" && rebooting) {
            rebooting = false;
            notices.emplace_back("VM is back up.");
        }
    }
}

void ConsoleCommand::iter_events() {
    std::erase_if(IPCClient::get()->messages, [this](const Json::Value &msg) {
        if (msg.get("type", "").asString() != "event") return false;
        process_event(msg.get("data", Json::Value::null));
        return true;
    });
}

void ConsoleCommand::drain_events() {
    auto ipc = IPCClient::get();
    pollfd pfd{ipc->get_fd(), POLLIN, 0};
    // Bounded, so that a flood of events does not keep the keyboard waiting.
    for (int i = 0; i < 64 && poll(&pfd, 1, 0) > 0; i++) ipc->wait_for_message();
    iter_events();
}

void ConsoleCommand::reattach() {
    for (int attempt = 0;; attempt++) try {
        Json::Value req;
        req["command"] = "vm_status";
        req["vm_id"] = vm_id;
        auto state = IPCClient::reconnect()->send_request(req).get("state", "stopped").asString();
        // Its end was among the events that did not reach us.
        if (running && !rebooting && (state.empty() || state == "stopped")) {
            notices.emplace_back("VM exited.");
            running = false;
        }
        output = true;
        return;
    } catch (const std::exception &) {
        if (attempt == 2) throw;
    }
}

void ConsoleCommand::console_attach(
    bool is_raw, const std::string &vm, const std::string &stream_name
) {
    auto ipc = IPCClient::get();
    vm_id = resolve_vm_id(vm);
    stream = stream_name;
    bool tty = isatty(STDIN_FILENO);
    bool read_stdin = tty || is_raw;
    bool readable, writable;
    {
        Json::Value req;
        req["command"] = "vm_status";
        req["vm_id"] = vm_id;
        auto resp = ipc->send_request(req);
        auto state = resp.get("state", "stopped").asString();
        if (state.empty() || state == "stopped")
            throw std::runtime_error(std::format("VM {} is not running.", vm_id));
    }
    if (tty) {
        fprintf(
            stderr,
            "[droidvm] Attached to VM \"%s\" stream \"%s\"\n",
            vm_id.c_str(), stream.c_str()
        );
        if (!is_raw) fprintf(stderr, "Press Ctrl-] to detach.\n");
    }
    struct termios orig_termios{};
    if (tty) {
        tcgetattr(STDIN_FILENO, &orig_termios);
        struct termios raw = orig_termios;
        raw.c_lflag &= ~(ICANON | ECHO | ISIG);
        raw.c_cc[VMIN] = 0;
        raw.c_cc[VTIME] = 0;
        tcsetattr(STDIN_FILENO, TCSANOW, &raw);
    }
    ConsoleHistory history(vm_id, stream);
    bool more = history.next_page();
    // Stop at the end seen first: the rest comes while the keyboard works.
    for (const auto target = history.end; more && history.offset < target;) more = history.next_page();
    {
        Json::Value req;
        req["command"] = "vm_console_info";
        req["vm_id"] = vm_id;
        req["stream"] = stream;
        auto resp = ipc->send_request(req);
        readable = resp["data"]["readable"].asBool();
        writable = resp["data"]["writable"].asBool();
        if (!readable) {
            if (tty)
                tcsetattr(STDIN_FILENO, TCSANOW, &orig_termios);
            fprintf(stderr, "\n[droidvm] Console stream is not readable.\n");
            return;
        }
    }
    running = true;
    signal(SIGHUP, exit);
    if (tty) {
        usleep(200000);
        clear_read_buffer(STDIN_FILENO);
    }
    // Attempts to reattach since something was read, so that an error that stays ends it.
    int attempts = 0;
    // One more look after the last event: when they come too fast, the daemon leaves some out.
    bool look_again = false;
    output = true;
    while (running || output || !notices.empty()) try {
        pollfd fds[2];
        int nfds = 0;
        int ret;
        iter_events();
        if (output) {
            output = history.next_page();
            look_again = true;
            attempts = 0;
        }
        if (!output) {
            for (const auto &notice: notices) fprintf(stderr, "\n[droidvm] %s\n", notice.c_str());
            notices.clear();
        }
        if (!running) continue;
        ipc = IPCClient::get();
        fds[nfds++] = {ipc->get_fd(), POLLIN, 0};
        if (read_stdin) fds[nfds++] = {STDIN_FILENO, POLLIN, 0};
        // Asking for the history may have brought events along.
        const bool waiting = !output && ipc->messages.empty();
        ret = poll(fds, nfds, waiting ? 1000 : 0);
        if (ret < 0) {
            if (errno == EINTR) continue;
            perror("poll");
            break;
        }
        if (ret == 0 && waiting && look_again) {
            look_again = false;
            output = history.next_page();
        }
        if (fds[0].revents) drain_events();
        if (read_stdin && nfds > 1 && (fds[1].revents & (POLLIN | POLLHUP | POLLERR))) {
            char buf[256];
            ssize_t n = read(STDIN_FILENO, buf, sizeof(buf));
            if (n <= 0) {
                if (!tty) break;
                continue;
            }
            if (n > 0) {
                if (!is_raw && n == 1 && buf[0] == 0x1D) {
                    fprintf(stderr, "\n[droidvm] Detached.\n");
                    break;
                }
                if (!writable) {
                    static bool warned = false;
                    if (!warned) {
                        fprintf(stderr,
                                "\n[droidvm] Console stream is not writable. "
                                "Input will be ignored.\n");
                        warned = true;
                    }
                } else {
                    // The tty line discipline still has ICRNL set (we only touch
                    // c_lflag above), so the Enter key arrives here as LF. Windows
                    // SAC accepts LF, but the CMD channel's console only treats CR
                    // as Enter, so map LF back to CR before it reaches the guest.
                    // Linux getty is unaffected: its ICRNL turns CR back into NL.
                    // Same fix as cloud-hypervisor#1770 / PR #1771.
                    for (ssize_t i = 0; i < n; i++)
                        if (buf[i] == '\n') buf[i] = '\r';
                    Json::Value write_req;
                    write_req["command"] = "vm_console_write";
                    write_req["vm_id"] = vm_id;
                    write_req["stream"] = stream;
                    write_req["data"] = std::string(buf, n);
                    // Not sent again when this fails: it may have arrived.
                    ipc->send_request(write_req);
                }
            }
        }
    } catch (const std::exception &e) {
        std::string problem = e.what();
        if (++attempts <= 3) try {
            reattach();
            continue;
        } catch (const std::exception &again) {
            problem = again.what();
        }
        fprintf(stderr, "\n[droidvm] Daemon disconnected: %s\n", problem.c_str());
        break;
    }
    if (tty)
        tcsetattr(STDIN_FILENO, TCSANOW, &orig_termios);
}

int ConsoleCommand::run(int argc, char *argv[]) {
    bool is_raw = false;
    if (argc >= 3 && strcmp(argv[2], "--raw") == 0) {
        is_raw = true;
        argc--;
        argv++;
    }
    if (argc < 3) {
        fprintf(stderr, "Usage: %s %s %s\n", argv[0], name(), usage());
        return 1;
    }
    if (argc < 4) {
        console_list(argv[2]);
    } else {
        console_attach(is_raw, argv[2], argv[3]);
    }
    return 0;
}

void command_register_console(CommandRegistry &registry) {
    registry.register_command(std::make_unique<ConsoleCommand>());
}
