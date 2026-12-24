// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.daemon;

import androidx.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Daemon IPC client for offline Windows installation, UUP catalog query, and offline Windows
 * disk servicing backed by {@code wintool}.
 */
public final class WindowsOperationClient {
    public static final String CAPABILITY = "tasks-v1";
    private final VmConfigClient.Rpc rpc;

    public WindowsOperationClient(VmConfigClient.Rpc rpc) {
        this.rpc = rpc;
    }

    public static final class Task {
        public final String epoch;
        public final String id;

        public Task(String epoch, String id) {
            this.epoch = epoch;
            this.id = id;
        }
    }

    public static final class Status {
        public final String state;
        public final String phase;
        public final String unit;
        public final String errorCode;
        public final String message;
        public final long completed;
        public final long total;
        public final String fileName;
        public final long fileDone;
        public final long fileTotal;
        public final long fileIndex;
        public final long fileCount;
        public final long speedBps;
        public final boolean hasCacheSummary;
        public final long cachedFiles;
        public final long cachedBytes;
        public final long downloadFiles;
        public final long downloadBytes;
        public final long totalFiles;
        public final long totalBytes;
        public final JSONObject result;

        public Status(JSONObject task) {
            state = task.optString("state", "");
            phase = task.optString("phase", "");
            unit = task.optString("unit", "");
            completed = parseCount(task.optString("completed", "0"));
            total = parseCount(task.optString("total", "0"));
            JSONObject details = task.optJSONObject("details");
            if (details != null) {
                fileName = details.optString("file", "");
                fileDone = parseDetailLong(details, "file_done");
                fileTotal = parseDetailLong(details, "file_total");
                fileIndex = parseDetailLong(details, "file_index");
                fileCount = parseDetailLong(details, "file_count");
                speedBps = parseDetailLong(details, "speed_bps");
                hasCacheSummary = details.has("cached_files");
                cachedFiles = parseDetailLong(details, "cached_files");
                cachedBytes = parseDetailLong(details, "cached_bytes");
                downloadFiles = parseDetailLong(details, "download_files");
                downloadBytes = parseDetailLong(details, "download_bytes");
                totalFiles = parseDetailLong(details, "total_files");
                totalBytes = parseDetailLong(details, "total_bytes");
            } else {
                fileName = "";
                fileDone = 0L;
                fileTotal = 0L;
                fileIndex = 0L;
                fileCount = 0L;
                speedBps = 0L;
                hasCacheSummary = false;
                cachedFiles = 0L;
                cachedBytes = 0L;
                downloadFiles = 0L;
                downloadBytes = 0L;
                totalFiles = 0L;
                totalBytes = 0L;
            }
            JSONObject error = task.optJSONObject("error");
            errorCode = error == null ? null : error.optString("code", "UNKNOWN");
            message = error == null ? null : error.optString("message", "");
            result = task.optJSONObject("result");
        }

        public boolean hasFileProgress() {
            return fileName != null && !fileName.isEmpty() && fileTotal > 0;
        }

        private static long parseDetailLong(JSONObject obj, String key) {
            if (obj == null || !obj.has(key) || obj.isNull(key)) return 0L;
            Object raw = obj.opt(key);
            if (raw instanceof Number) return ((Number) raw).longValue();
            return parseCount(String.valueOf(raw));
        }

        public boolean terminal() {
            return "succeeded".equals(state) || "failed".equals(state) || "cancelled".equals(state);
        }

        public boolean succeeded() {
            return "succeeded".equals(state);
        }

        @Nullable
        public String payloadErrorCode() {
            if (result == null) return null;
            JSONObject payload = result.optJSONObject("payload");
            if (payload == null) return null;
            String code = payload.optString("errorCode", "");
            return code.isEmpty() ? null : code;
        }

        public Double percent() {
            if (total <= 0 || completed < 0) return null;
            double value = completed * 100.0 / total;
            return Math.max(0.0, Math.min(100.0, value));
        }

        public SourceInfo sourceInfo() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("sourceInfo");
            return raw == null ? null : new SourceInfo(raw);
        }

        public UupOptions uupOptions() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("uupOptions");
            return raw == null ? null : new UupOptions(raw);
        }

        public String createdGuid() {
            if (result == null) return "";
            return optStr(result, "createdGuid");
        }

        public UupCatalog uupCatalog() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("uupCatalog");
            return raw == null ? null : new UupCatalog(raw);
        }

        public UupVariants uupVariants() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("uupVariants");
            return raw == null ? null : new UupVariants(raw);
        }

        public DiskInspection diskInspection() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("diskInspection");
            return raw == null ? null : new DiskInspection(raw);
        }

        public List<BcdObject> bcdObjects() {
            if (result == null) return Collections.emptyList();
            JSONArray raw = result.optJSONArray("bcdObjects");
            if (raw == null) return Collections.emptyList();
            List<BcdObject> list = new ArrayList<>();
            for (int i = 0; i < raw.length(); i++) {
                JSONObject item = raw.optJSONObject(i);
                if (item != null) list.add(new BcdObject(item));
            }
            return Collections.unmodifiableList(list);
        }

        public DriverDetail driverDetail() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("driverDetail");
            return raw == null ? null : new DriverDetail(raw);
        }

        public List<CapabilityInfo> capabilities() {
            if (result == null) return Collections.emptyList();
            JSONArray raw = result.optJSONArray("capabilities");
            if (raw == null) return Collections.emptyList();
            List<CapabilityInfo> list = new ArrayList<>();
            for (int i = 0; i < raw.length(); i++) {
                JSONObject item = raw.optJSONObject(i);
                if (item != null) list.add(new CapabilityInfo(item));
            }
            return Collections.unmodifiableList(list);
        }

        public DiskFiles diskFiles() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("diskFiles");
            return raw == null ? null : new DiskFiles(raw);
        }

        public BuiltinDriversInfo builtinDrivers() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("builtinDrivers");
            return raw == null ? null : new BuiltinDriversInfo(raw);
        }

        public CatalogSearch catalogSearch() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("catalogSearch");
            return raw == null ? null : new CatalogSearch(raw);
        }

        public CatalogFiles catalogFiles() {
            if (result == null) return null;
            JSONObject raw = result.optJSONObject("catalogFiles");
            return raw == null ? null : new CatalogFiles(raw);
        }

        public JSONObject payload() {
            if (result == null) return null;
            return result.optJSONObject("payload");
        }

        public String outputPath() {
            if (result == null || result.isNull("outputPath")) return "";
            return result.optString("outputPath", "");
        }

        public String diskId() {
            if (result == null || result.isNull("diskId")) return "";
            return result.optString("diskId", "");
        }

        public String resultMessage() {
            if (result == null || result.isNull("message")) return "";
            return result.optString("message", "");
        }

        private static long parseCount(String text) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    public static final class SourceImage {
        public final int index;
        public final String name;
        public final String edition;
        public final String arch;
        public final String language;
        public final String build;
        public final String expandedBytes;

        SourceImage(JSONObject obj) {
            index = obj.optInt("index", 1);
            name = obj.optString("name", "");
            edition = obj.optString("edition", "");
            arch = obj.optString("arch", "");
            language = obj.optString("language", "");
            build = obj.optString("build", "");
            expandedBytes = obj.optString("expandedBytes", "");
        }
    }

    public static final class SourceInfo {
        public final String source;
        public final String member;
        public final String compression;
        public final String bytes;
        public final List<SourceImage> images;

        SourceInfo(JSONObject obj) {
            source = obj.optString("source", "");
            member = obj.optString("member", "");
            compression = obj.optString("compression", "");
            bytes = obj.optString("bytes", "0");
            List<SourceImage> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("images");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new SourceImage(item));
                }
            }
            images = Collections.unmodifiableList(list);
        }
    }

    public static final class UupItem {
        public final String id;
        public final int revision;
        public final String architecture;
        public final String build;
        public final String title;

        UupItem(JSONObject obj) {
            id = obj.optString("id", "");
            revision = obj.optInt("revision", 1);
            architecture = obj.optString("architecture", "");
            build = obj.optString("build", "");
            title = obj.optString("title", "");
        }
    }

    public static final class UupCatalog {
        public final int total;
        public final List<UupItem> items;

        UupCatalog(JSONObject obj) {
            total = obj.optInt("total", 0);
            List<UupItem> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("items");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new UupItem(item));
                }
            }
            items = Collections.unmodifiableList(list);
        }
    }

    public static final class UupEdition {
        public final String id;
        public final String name;

        UupEdition(JSONObject obj) {
            id = obj.optString("id", "");
            name = obj.optString("name", id);
        }
    }

    public static final class UupLanguage {
        public final String languageId;
        public final String languageName;
        public final List<UupEdition> editions;

        UupLanguage(JSONObject obj) {
            languageId = obj.optString("languageId", "");
            languageName = obj.optString("languageName", languageId);
            List<UupEdition> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("editions");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new UupEdition(item));
                }
            }
            editions = Collections.unmodifiableList(list);
        }
    }

    public static final class UupVariants {
        public final List<UupLanguage> items;

        UupVariants(JSONObject obj) {
            List<UupLanguage> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("items");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new UupLanguage(item));
                }
            }
            items = Collections.unmodifiableList(list);
        }
    }

    public static final class DriverInfo {
        public final String driverStoreName;
        public final String publishedName;
        public final String originalFileName;
        public final String provider;
        public final String classGuid;
        public final String version;
        public final long dateUnix;
        public final boolean inbox;

        DriverInfo(JSONObject obj) {
            driverStoreName = optStr(obj, "driverStoreName");
            publishedName = optStr(obj, "publishedName");
            originalFileName = optStr(obj, "originalFileName");
            provider = optStr(obj, "provider");
            classGuid = optStr(obj, "classGuid");
            version = optStr(obj, "version");
            dateUnix = obj.optLong("dateUnix", 0L);
            inbox = obj.optBoolean("inbox", false);
        }
    }

    public static final class BcdObject {
        public final String id;
        public final String alias;
        public final String type;
        public final String description;
        public final Boolean testsigning;
        public final Map<String, String> elements;

        BcdObject(JSONObject obj) {
            id = optStr(obj, "id");
            alias = optStr(obj, "alias");
            type = optStr(obj, "type");
            description = optStr(obj, "description");
            testsigning = obj.has("testsigning") && !obj.isNull("testsigning")
                ? obj.optBoolean("testsigning") : null;
            Map<String, String> map = new LinkedHashMap<>();
            JSONObject elems = obj.optJSONObject("elements");
            if (elems != null) {
                Iterator<String> keys = elems.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    map.put(key, optStr(elems, key));
                }
            }
            elements = Collections.unmodifiableMap(map);
        }

        public String element(String key) {
            if (key == null) return "";
            String direct = elements.get(key);
            if (direct != null) return direct;
            for (Map.Entry<String, String> entry : elements.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(key)) {
                    return entry.getValue();
                }
            }
            return "";
        }
    }

    public static final class CapabilityInfo {
        public final String name;
        public final String state;

        CapabilityInfo(JSONObject obj) {
            name = optStr(obj, "name");
            state = optStr(obj, "state");
        }

        public boolean installed() {
            return "Installed".equalsIgnoreCase(state) || "Present".equalsIgnoreCase(state);
        }
    }

    public static final class DiskFileEntry {
        public final String name;
        public final String path;
        public final boolean isDir;
        public final String size;

        DiskFileEntry(JSONObject obj) {
            name = optStr(obj, "name");
            path = optStr(obj, "path");
            isDir = obj.optBoolean("isDir", false);
            size = optStr(obj, "size");
        }
    }

    public static final class DiskFiles {
        public final String partition;
        public final String path;
        public final int totalCount;
        public final boolean truncated;
        public final List<DiskFileEntry> entries;

        DiskFiles(JSONObject obj) {
            partition = optStr(obj, "partition");
            path = optStr(obj, "path");
            List<DiskFileEntry> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("entries");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new DiskFileEntry(item));
                }
            }
            entries = Collections.unmodifiableList(list);
            totalCount = obj.optInt("totalCount", list.size());
            truncated = obj.optBoolean("truncated", false);
        }
    }

    public static final class CatalogUpdate {
        public final String updateId;
        public final String title;
        public final String products;
        public final String classification;
        public final String lastUpdated;
        public final String version;
        public final String size;
        public final String sizeText;

        CatalogUpdate(JSONObject obj) {
            updateId = optStr(obj, "updateId");
            title = optStr(obj, "title");
            products = optStr(obj, "products");
            classification = optStr(obj, "classification");
            lastUpdated = optStr(obj, "lastUpdated");
            version = optStr(obj, "version");
            size = optStr(obj, "size");
            sizeText = optStr(obj, "sizeText");
        }
    }

    public static final class CatalogSearch {
        public final String query;
        public final int total;
        public final int page;
        public final int pages;
        public final boolean truncated;
        public final List<CatalogUpdate> updates;

        CatalogSearch(JSONObject obj) {
            query = optStr(obj, "query");
            total = obj.optInt("total", 0);
            page = obj.optInt("page", 0);
            pages = obj.optInt("pages", 0);
            truncated = obj.optBoolean("truncated", false);
            List<CatalogUpdate> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("updates");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new CatalogUpdate(item));
                }
            }
            updates = Collections.unmodifiableList(list);
        }
    }

    public static final class CatalogFile {
        public final String name;
        public final String url;
        public final String sha256;
        public final String sha1;
        public final String status;
        public final String size;
        public final String path;
        public final String extractedDir;

        CatalogFile(JSONObject obj) {
            name = optStr(obj, "name");
            url = optStr(obj, "url");
            sha256 = optStr(obj, "sha256");
            sha1 = optStr(obj, "sha1");
            status = optStr(obj, "status");
            size = optStr(obj, "size");
            path = optStr(obj, "path");
            extractedDir = optStr(obj, "extractedDir");
        }
    }

    public static final class CatalogFiles {
        public final String updateId;
        public final String title;
        public final List<CatalogFile> files;

        CatalogFiles(JSONObject obj) {
            updateId = optStr(obj, "updateId");
            title = optStr(obj, "title");
            List<CatalogFile> list = new ArrayList<>();
            JSONArray array = obj.optJSONArray("files");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) list.add(new CatalogFile(item));
                }
            }
            files = Collections.unmodifiableList(list);
        }
    }

    public static final class DriverDeviceInfo {
        public final String architecture;
        public final String description;
        public final String hardwareId;
        public final List<String> compatibleIds;
        public final String manufacturer;
        public final String serviceName;

        DriverDeviceInfo(JSONObject obj) {
            architecture = optStr(obj, "architecture");
            description = optStr(obj, "description");
            hardwareId = optStr(obj, "hardwareId");
            manufacturer = optStr(obj, "manufacturer");
            serviceName = optStr(obj, "serviceName");
            List<String> ids = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("compatibleIds");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "");
                    if (!s.isEmpty()) ids.add(s);
                }
            }
            compatibleIds = Collections.unmodifiableList(ids);
        }
    }

    public static final class DriverDetail {
        public final String publishedName;
        public final String driverStorePath;
        public final String className;
        public final String classGuid;
        public final String date;
        public final String version;
        public final boolean bootCritical;
        public final int count;
        public final List<String> architectures;
        public final List<DriverDeviceInfo> devices;

        DriverDetail(JSONObject obj) {
            publishedName = optStr(obj, "publishedName");
            driverStorePath = optStr(obj, "driverStorePath");
            className = optStr(obj, "className");
            classGuid = optStr(obj, "classGuid");
            date = optStr(obj, "date");
            version = optStr(obj, "version");
            bootCritical = obj.optBoolean("bootCritical", false);
            count = obj.optInt("count", 0);
            List<String> archs = new ArrayList<>();
            JSONArray aArr = obj.optJSONArray("architectures");
            if (aArr != null) {
                for (int i = 0; i < aArr.length(); i++) {
                    String s = aArr.optString(i, "");
                    if (!s.isEmpty()) archs.add(s);
                }
            }
            architectures = Collections.unmodifiableList(archs);
            List<DriverDeviceInfo> devs = new ArrayList<>();
            JSONArray dArr = obj.optJSONArray("devices");
            if (dArr != null) {
                for (int i = 0; i < dArr.length(); i++) {
                    JSONObject item = dArr.optJSONObject(i);
                    if (item != null) devs.add(new DriverDeviceInfo(item));
                }
            }
            devices = Collections.unmodifiableList(devs);
        }
    }

    public static final class BcdTarget {
        public final String diskId;
        public final String bcdPath;

        private BcdTarget(String diskId, String bcdPath) {
            this.diskId = diskId;
            this.bcdPath = bcdPath;
        }

        public static BcdTarget forDisk(String diskId) {
            return new BcdTarget(diskId, null);
        }

        public static BcdTarget forFile(String bcdPath) {
            return new BcdTarget(null, bcdPath);
        }

        public boolean isDisk() {
            return diskId != null && !diskId.isEmpty();
        }

        public boolean isFile() {
            return bcdPath != null && !bcdPath.isEmpty();
        }

        public JSONObject applyTo(JSONObject op) throws JSONException {
            if (isDisk()) op.put("diskId", diskId);
            else if (isFile()) op.put("bcdPath", bcdPath);
            return op;
        }
    }

    public static final class UupOptionVersion {
        public final String id;
        public final String name;
        public final String query;
        public final int count;
        public final List<String> architectures;
        public final String latestBuild;
        public final Map<String, String> latestBuilds;

        public UupOptionVersion(JSONObject obj) {
            id = optStr(obj, "id");
            name = optStr(obj, "name");
            query = optStr(obj, "query");
            count = obj.optInt("count", 0);
            latestBuild = optStr(obj, "latestBuild");
            List<String> arches = new ArrayList<>();
            JSONArray a = obj.optJSONArray("architectures");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    String v = a.optString(i, "");
                    if (!v.isEmpty()) arches.add(v);
                }
            }
            architectures = Collections.unmodifiableList(arches);
            Map<String, String> lb = new LinkedHashMap<>();
            JSONObject lbObj = obj.optJSONObject("latestBuilds");
            if (lbObj != null) {
                Iterator<String> keys = lbObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    lb.put(k, optStr(lbObj, k));
                }
            }
            latestBuilds = Collections.unmodifiableMap(lb);
        }

        public String latestBuildForArch(String arch) {
            if (arch != null && !arch.isEmpty()) {
                String byArch = latestBuilds.get(arch.toLowerCase(java.util.Locale.ROOT));
                if (byArch != null && !byArch.isEmpty()) return byArch;
            }
            return latestBuild.isEmpty() ? null : latestBuild;
        }
    }

    public static final class UupOptionFamily {
        public final String id;
        public final String name;
        public final List<UupOptionVersion> versions;

        public UupOptionFamily(JSONObject obj) {
            id = optStr(obj, "id");
            name = optStr(obj, "name");
            List<UupOptionVersion> list = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("versions");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) list.add(new UupOptionVersion(item));
                }
            }
            versions = Collections.unmodifiableList(list);
        }
    }

    public static final class UupOptionChannel {
        public final String id;
        public final String name;
        public final String ring;
        public final String query;
        public final int count;
        public final List<String> architectures;
        public final String latestBuild;
        public final Map<String, String> latestBuilds;

        public UupOptionChannel(JSONObject obj) {
            id = optStr(obj, "id");
            name = optStr(obj, "name");
            ring = optStr(obj, "ring");
            query = optStr(obj, "query");
            count = obj.optInt("count", 0);
            latestBuild = optStr(obj, "latestBuild");
            List<String> arches = new ArrayList<>();
            JSONArray a = obj.optJSONArray("architectures");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    String v = a.optString(i, "");
                    if (!v.isEmpty()) arches.add(v);
                }
            }
            architectures = Collections.unmodifiableList(arches);
            Map<String, String> lb = new LinkedHashMap<>();
            JSONObject lbObj = obj.optJSONObject("latestBuilds");
            if (lbObj != null) {
                Iterator<String> keys = lbObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    lb.put(k, optStr(lbObj, k));
                }
            }
            latestBuilds = Collections.unmodifiableMap(lb);
        }

        public String queryForArch(String arch) {
            if (arch != null && latestBuilds.containsKey(arch)) {
                String b = latestBuilds.get(arch);
                if (b != null && !b.isEmpty()) return b;
            }
            return query;
        }
    }

    public static final class UupOptions {
        public final List<UupOptionFamily> families;
        public final List<UupOptionChannel> channels;
        public final List<String> architectures;

        public UupOptions(JSONObject obj) {
            List<UupOptionFamily> fams = new ArrayList<>();
            JSONArray fArr = obj.optJSONArray("families");
            if (fArr != null) {
                for (int i = 0; i < fArr.length(); i++) {
                    JSONObject item = fArr.optJSONObject(i);
                    if (item != null) fams.add(new UupOptionFamily(item));
                }
            }
            families = Collections.unmodifiableList(fams);

            List<UupOptionChannel> chans = new ArrayList<>();
            JSONArray cArr = obj.optJSONArray("channels");
            if (cArr != null) {
                for (int i = 0; i < cArr.length(); i++) {
                    JSONObject item = cArr.optJSONObject(i);
                    if (item != null) chans.add(new UupOptionChannel(item));
                }
            }
            channels = Collections.unmodifiableList(chans);

            List<String> arches = new ArrayList<>();
            JSONArray aArr = obj.optJSONArray("architectures");
            if (aArr != null) {
                for (int i = 0; i < aArr.length(); i++) {
                    String v = aArr.optString(i, "");
                    if (!v.isEmpty()) arches.add(v);
                }
            }
            architectures = Collections.unmodifiableList(arches);
        }
    }

    public static final class DiskPartition {
        public final int index;
        public final String name;
        public final String typeGuid;
        public final String typeName;
        public final String uniqueGuid;
        public final String filesystem;
        public final long startBytes;
        public final long sizeBytes;
        public final boolean bootable;

        DiskPartition(JSONObject obj) {
            index = obj.optInt("index", 0);
            name = optStr(obj, "name");
            typeGuid = optStr(obj, "typeGuid");
            typeName = optStr(obj, "typeName");
            uniqueGuid = optStr(obj, "uniqueGuid");
            filesystem = optStr(obj, "filesystem");
            startBytes = parseLongStr(optStr(obj, "startBytes"));
            sizeBytes = parseLongStr(optStr(obj, "sizeBytes"));
            bootable = obj.optBoolean("bootable", false);
        }

        private static long parseLongStr(String s) {
            if (s == null || s.isEmpty()) return 0L;
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
    }

    public static final class PartitionTable {
        public final String scheme;
        public final String diskGuid;
        public final int sectorSize;
        public final long diskSize;
        public final List<DiskPartition> partitions;

        PartitionTable(JSONObject obj) {
            scheme = optStr(obj, "scheme");
            diskGuid = optStr(obj, "diskGuid");
            sectorSize = obj.optInt("sectorSize", 512);
            diskSize = DiskPartition.parseLongStr(optStr(obj, "diskSize"));
            List<DiskPartition> list = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("partitions");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) list.add(new DiskPartition(item));
                }
            }
            partitions = Collections.unmodifiableList(list);
        }
    }

    public static final class DiskInspection {
        public final String version;
        public final String editionId;
        public final String displayVersion;
        public final String productName;
        public final String architecture;
        public final List<DriverInfo> drivers;
        public final List<BcdObject> bcdObjects;
        public final PartitionTable partitionTable;

        DiskInspection(JSONObject obj) {
            version = obj.optString("version", "");
            editionId = obj.optString("editionId", "");
            displayVersion = obj.optString("displayVersion", "");
            productName = obj.optString("productName", "");
            architecture = obj.optString("architecture", "");
            List<DriverInfo> drv = new ArrayList<>();
            JSONArray drvArray = obj.optJSONArray("drivers");
            if (drvArray != null) {
                for (int i = 0; i < drvArray.length(); i++) {
                    JSONObject item = drvArray.optJSONObject(i);
                    if (item != null) drv.add(new DriverInfo(item));
                }
            }
            drivers = Collections.unmodifiableList(drv);
            List<BcdObject> bcd = new ArrayList<>();
            JSONArray bcdArray = obj.optJSONArray("bcdObjects");
            if (bcdArray != null) {
                for (int i = 0; i < bcdArray.length(); i++) {
                    JSONObject item = bcdArray.optJSONObject(i);
                    if (item != null) bcd.add(new BcdObject(item));
                }
            }
            bcdObjects = Collections.unmodifiableList(bcd);
            JSONObject pt = obj.optJSONObject("partitionTable");
            partitionTable = pt == null ? null : new PartitionTable(pt);
        }
    }

    private static String optStr(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        return obj.optString(key, "");
    }

    private JSONObject call(JSONObject request) throws IOException, JSONException {
        JSONObject response = rpc.request(request);
        if (response == null || !(response.opt("success") instanceof Boolean)) {
            throw new IOException("Missing or invalid Windows operation response");
        }
        if (!response.getBoolean("success")) {
            throw new VmConfigClient.RemoteFailure(response);
        }
        return response;
    }

    public boolean isAvailable() throws IOException, JSONException {
        JSONObject caps = call(new JSONObject().put("command", "capabilities"));
        return CAPABILITY.equals(caps.optString("windows_operations", ""));
    }

    public Task start(JSONObject operation) throws IOException, JSONException {
        JSONObject request = new JSONObject()
            .put("command", "windows_operation_start")
            .put("operation", operation);
        JSONObject response = call(request);
        String epoch = response.optString("epoch", "");
        String id = response.optString("task_id", "");
        if (epoch.isEmpty() || id.isEmpty()) {
            throw new IOException("Missing Windows operation task reference");
        }
        return new Task(epoch, id);
    }

    public Status status(Task task) throws IOException, JSONException {
        return new Status(call(new JSONObject()
            .put("command", "task_get")
            .put("epoch", task.epoch)
            .put("task_id", task.id)).getJSONObject("task"));
    }

    public Status await(Task task, Consumer<Status> onProgress)
        throws IOException, JSONException, InterruptedException {
        for (;;) {
            Status current = status(task);
            if (current.terminal()) return current;
            if (onProgress != null) onProgress.accept(current);
            Thread.sleep(250);
        }
    }

    public Status cancel(Task task) throws IOException, JSONException {
        return new Status(call(new JSONObject()
            .put("command", "task_cancel")
            .put("epoch", task.epoch)
            .put("task_id", task.id)).getJSONObject("task"));
    }

    public static JSONObject inspectSourceOp(String sourcePath) throws JSONException {
        return new JSONObject()
            .put("action", "inspect-source")
            .put("sourcePath", sourcePath);
    }

    public static JSONObject uupOptionsOp() throws JSONException {
        return new JSONObject().put("action", "uup-options");
    }

    public static JSONObject uupUpdatesOp(String architecture, String query, int limit) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "uup-updates")
            .put("architecture", architecture)
            .put("limit", limit);
        if (query != null && !query.isEmpty()) {
            op.put("query", query);
        }
        return op;
    }

    public static JSONObject uupVariantsOp(String updateId, int revision) throws JSONException {
        return new JSONObject()
            .put("action", "uup-variants")
            .put("updateId", updateId)
            .put("revision", revision);
    }

    public static boolean isDiskOutputFormat(String format) {
        return "disk".equals(format) || "qcow2".equals(format) || "raw".equals(format)
            || "vhd".equals(format) || "vhdx".equals(format);
    }

    public static JSONObject uupBuildOp(
        String architecture,
        String catalogBuild,
        String language,
        String edition,
        String outputKind,
        String outputPath,
        int sizeMib
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "uup-build")
            .put("architecture", architecture)
            .put("language", language)
            .put("edition", edition)
            .put("outputKind", outputKind)
            .put("outputPath", outputPath);
        if (catalogBuild != null && !catalogBuild.isEmpty()) {
            op.put("catalogBuild", catalogBuild);
        }
        if (isDiskOutputFormat(outputKind) && sizeMib >= 8192) {
            op.put("sizeMib", sizeMib);
        }
        return op;
    }

    public static JSONObject buildDiskOp(
        String sourcePath,
        int index,
        String outputPath,
        int sizeMib,
        String format
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "build-disk")
            .put("sourcePath", sourcePath)
            .put("index", index)
            .put("outputPath", outputPath)
            .put("format", format);
        if (isDiskOutputFormat(format) && sizeMib >= 8192) {
            op.put("sizeMib", sizeMib);
        }
        return op;
    }

    public static JSONObject inspectDiskOp(String diskId) throws JSONException {
        return inspectDiskOp(diskId, false);
    }

    public static JSONObject inspectDiskOp(String diskId, boolean includeInboxDrivers) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "inspect-disk")
            .put("diskId", diskId);
        if (includeInboxDrivers) {
            op.put("includeInboxDrivers", true);
        }
        return op;
    }

    public static JSONObject removeDriverOp(String diskId, List<String> publishedNames) throws JSONException {
        JSONArray array = new JSONArray();
        for (String name : publishedNames) {
            array.put(name);
        }
        return new JSONObject()
            .put("action", "remove-driver")
            .put("diskId", diskId)
            .put("publishedNames", array);
    }

    public static JSONObject inspectBcdOp(BcdTarget target) throws JSONException {
        return target.applyTo(new JSONObject().put("action", "inspect-bcd"));
    }

    public static JSONObject driverInfoOp(String diskId, String driverName) throws JSONException {
        return new JSONObject()
            .put("action", "driver-info")
            .put("diskId", diskId)
            .put("driverName", driverName);
    }

    public static JSONObject bcdDeleteValueOp(String diskId, String object, String element) throws JSONException {
        return bcdDeleteValueOp(BcdTarget.forDisk(diskId), object, element);
    }

    public static JSONObject bcdDeleteValueOp(BcdTarget target, String object, String element) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-deletevalue")
            .put("object", object)
            .put("element", element));
    }

    public static JSONObject bcdDefaultOp(String diskId, String object) throws JSONException {
        return bcdDefaultOp(BcdTarget.forDisk(diskId), object);
    }

    public static JSONObject bcdDefaultOp(BcdTarget target, String object) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-default")
            .put("object", object));
    }

    public static JSONObject bcdTimeoutOp(String diskId, int seconds) throws JSONException {
        return bcdTimeoutOp(BcdTarget.forDisk(diskId), seconds);
    }

    public static JSONObject bcdTimeoutOp(BcdTarget target, int seconds) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-timeout")
            .put("seconds", seconds));
    }

    public static JSONObject bcdCopyOp(String diskId, String object, String description) throws JSONException {
        return bcdCopyOp(BcdTarget.forDisk(diskId), object, description);
    }

    public static JSONObject bcdCopyOp(BcdTarget target, String object, String description) throws JSONException {
        JSONObject op = target.applyTo(new JSONObject()
            .put("action", "bcd-copy")
            .put("object", object));
        if (description != null && !description.isEmpty()) {
            op.put("description", description);
        }
        return op;
    }

    public static final class BcdEntrySpec {
        public final String template;
        public final String description;
        public String sourceObject;
        public String path;
        public String systemRoot;
        public String deviceSpec;
        public String parentDevice;
        public String devicePath;
        public String sdiPath;
        public Boolean winpe;
        public Boolean detectHal;

        public BcdEntrySpec(String template, String description) {
            this.template = template;
            this.description = description;
        }

        public BcdEntrySpec sourceObject(String sourceObject) {
            this.sourceObject = sourceObject;
            return this;
        }

        public BcdEntrySpec path(String path) {
            this.path = path;
            return this;
        }

        public BcdEntrySpec systemRoot(String systemRoot) {
            this.systemRoot = systemRoot;
            return this;
        }

        public BcdEntrySpec deviceSpec(String deviceSpec) {
            this.deviceSpec = deviceSpec;
            return this;
        }

        public BcdEntrySpec parentDevice(String parentDevice) {
            this.parentDevice = parentDevice;
            return this;
        }

        public BcdEntrySpec devicePath(String devicePath) {
            this.devicePath = devicePath;
            return this;
        }

        public BcdEntrySpec sdiPath(String sdiPath) {
            this.sdiPath = sdiPath;
            return this;
        }

        public BcdEntrySpec winpe(Boolean winpe) {
            this.winpe = winpe;
            return this;
        }

        public BcdEntrySpec detectHal(Boolean detectHal) {
            this.detectHal = detectHal;
            return this;
        }
    }

    public static JSONObject bcdAddEntryOp(BcdTarget target, BcdEntrySpec spec) throws JSONException {
        JSONObject op = target.applyTo(new JSONObject()
            .put("action", "bcd-add-entry")
            .put("template", spec.template)
            .put("description", spec.description));
        if (spec.sourceObject != null && !spec.sourceObject.isEmpty()) op.put("sourceObject", spec.sourceObject);
        if (spec.path != null && !spec.path.isEmpty()) op.put("path", spec.path);
        if (spec.systemRoot != null && !spec.systemRoot.isEmpty()) op.put("systemRoot", spec.systemRoot);
        if (spec.deviceSpec != null && !spec.deviceSpec.isEmpty()) op.put("deviceSpec", spec.deviceSpec);
        if (spec.parentDevice != null && !spec.parentDevice.isEmpty()) op.put("parentDevice", spec.parentDevice);
        if (spec.devicePath != null && !spec.devicePath.isEmpty()) op.put("devicePath", spec.devicePath);
        if (spec.sdiPath != null && !spec.sdiPath.isEmpty()) op.put("sdiPath", spec.sdiPath);
        if (spec.winpe != null) op.put("winpe", spec.winpe);
        if (spec.detectHal != null) op.put("detectHal", spec.detectHal);
        return op;
    }

    public static JSONObject bcdDeleteOp(String diskId, String object) throws JSONException {
        return bcdDeleteOp(BcdTarget.forDisk(diskId), object);
    }

    public static JSONObject bcdDeleteOp(BcdTarget target, String object) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-delete")
            .put("object", object));
    }

    public static JSONObject listDiskFilesOp(String diskId, String partition, String path) throws JSONException {
        return listDiskFilesOp(diskId, partition, path, null);
    }

    public static JSONObject listDiskFilesOp(
        String diskId,
        String partition,
        String path,
        String query
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "list-disk-files")
            .put("diskId", diskId)
            .put("partition", partition);
        if (path != null && !path.isEmpty()) {
            op.put("path", path);
        }
        if (query != null && !query.trim().isEmpty()) {
            op.put("query", query.trim());
        }
        return op;
    }

    public static JSONObject diskFsReadOp(
        String diskId,
        String partition,
        String path,
        int maxBytes
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "disk-fs-read")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("path", path);
        if (maxBytes > 0) {
            op.put("maxBytes", maxBytes);
        }
        return op;
    }

    public static JSONObject diskFsExtractOp(
        String diskId,
        String partition,
        String path,
        String outputPath
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-extract")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("path", path)
            .put("outputPath", outputPath);
    }

    public static JSONObject diskFsWriteOp(
        String diskId,
        String partition,
        String sourcePath,
        String path
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-write")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("sourcePath", sourcePath)
            .put("path", path);
    }

    public static JSONObject diskFsMkdirOp(
        String diskId,
        String partition,
        String path
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-mkdir")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("path", path);
    }

    public static JSONObject diskFsDeleteOp(
        String diskId,
        String partition,
        String path
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-delete")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("path", path);
    }

    public static JSONObject diskFsRenameOp(
        String diskId,
        String partition,
        String path,
        String newPath
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-rename")
            .put("diskId", diskId)
            .put("partition", partition)
            .put("path", path)
            .put("newPath", newPath);
    }

    public static JSONObject diskFsClearDirtyOp(
        String diskId,
        String partition
    ) throws JSONException {
        return new JSONObject()
            .put("action", "disk-fs-clear-dirty")
            .put("diskId", diskId)
            .put("partition", partition);
    }

    public static JSONObject listCapabilitiesOp(String diskId) throws JSONException {
        return new JSONObject()
            .put("action", "list-capabilities")
            .put("diskId", diskId);
    }

    public static JSONObject removeCapabilityOp(String diskId, String capabilityName) throws JSONException {
        return new JSONObject()
            .put("action", "remove-capability")
            .put("diskId", diskId)
            .put("name", capabilityName);
    }

    public static final class BuiltinDriverEntry {
        public final String id;
        public final String inf;
        public final String name;
        public final String rootDevice;
        public final boolean essential;

        public BuiltinDriverEntry(JSONObject obj) {
            id = optStr(obj, "id");
            inf = optStr(obj, "inf");
            String n = optStr(obj, "name");
            name = n.isEmpty() ? id : n;
            rootDevice = optStr(obj, "rootDevice");
            essential = !obj.has("essential") || obj.optBoolean("essential", true);
        }
    }

    public static final class BuiltinDriversInfo {
        public final boolean available;
        public final String dir;
        public final String arch;
        public final String source;
        public final String commit;
        public final boolean hasCert;
        public final boolean testSigning;
        public final boolean realTimeIsUniversal;
        public final List<BuiltinDriverEntry> drivers;

        public BuiltinDriversInfo(JSONObject obj) {
            available = obj.optBoolean("available", false);
            dir = optStr(obj, "dir");
            String a = optStr(obj, "arch");
            arch = a.isEmpty() ? "arm64" : a;
            source = optStr(obj, "source");
            commit = optStr(obj, "commit");
            hasCert = obj.optBoolean("hasCert", false);
            testSigning = obj.optBoolean("testSigning", true);
            realTimeIsUniversal = obj.optBoolean("realTimeIsUniversal", true);
            List<BuiltinDriverEntry> list = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("drivers");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) list.add(new BuiltinDriverEntry(item));
                }
            }
            drivers = Collections.unmodifiableList(list);
        }

        public boolean supportsArch(String targetArch) {
            if (targetArch == null || targetArch.trim().isEmpty()) return true;
            String norm = targetArch.trim().toLowerCase(java.util.Locale.ROOT);
            if ("aarch64".equals(norm)) norm = "arm64";
            if ("x64".equals(norm) || "x86_64".equals(norm)) norm = "amd64";
            return arch.equalsIgnoreCase(norm);
        }
    }

    public static JSONObject listBuiltinDriversOp() throws JSONException {
        return new JSONObject().put("action", "list-builtin-drivers");
    }

    public static JSONObject installBuiltinDriversOp(
        String diskId,
        List<String> driverIds,
        boolean installCert,
        boolean enableTestSigning,
        boolean registerRootDevices,
        boolean setRtcUniversal
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "install-builtin-drivers")
            .put("diskId", diskId)
            .put("installCert", installCert)
            .put("enableTestSigning", enableTestSigning)
            .put("registerRootDevices", registerRootDevices)
            .put("setRtcUniversal", setRtcUniversal);
        if (driverIds != null && !driverIds.isEmpty()) {
            JSONArray arr = new JSONArray();
            for (String id : driverIds) {
                if (id != null && !id.trim().isEmpty()) arr.put(id.trim());
            }
            if (arr.length() > 0) op.put("driverIds", arr);
        }
        return op;
    }

    public static JSONObject attachBuiltinDrivers(
        JSONObject op,
        boolean installBuiltinDrivers,
        List<String> builtinDriverIds
    ) throws JSONException {
        if (!installBuiltinDrivers) return op;
        op.put("installBuiltinDrivers", true);
        if (builtinDriverIds != null && !builtinDriverIds.isEmpty()) {
            JSONArray arr = new JSONArray();
            for (String id : builtinDriverIds) {
                if (id != null && !id.trim().isEmpty()) arr.put(id.trim());
            }
            if (arr.length() > 0) op.put("builtinDriverIds", arr);
        }
        return op;
    }

    public static JSONObject addDriverOp(
        String diskId,
        String driverPath,
        boolean recurse,
        boolean stageOnly
    ) throws JSONException {
        return new JSONObject()
            .put("action", "add-driver")
            .put("diskId", diskId)
            .put("driverPath", driverPath)
            .put("recurse", recurse)
            .put("stageOnly", stageOnly);
    }

    public static JSONObject addCertificateOp(String diskId, String certPath, String store) throws JSONException {
        return new JSONObject()
            .put("action", "add-certificate")
            .put("diskId", diskId)
            .put("certPath", certPath)
            .put("stores", new JSONArray().put(store));
    }

    public static JSONObject bcdSetOp(String diskId, String object, String element, String value) throws JSONException {
        return bcdSetOp(BcdTarget.forDisk(diskId), object, element, value);
    }

    public static JSONObject bcdSetOp(BcdTarget target, String object, String element, String value) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-set")
            .put("object", object)
            .put("element", element)
            .put("value", value));
    }

    public static JSONObject setUnattendOp(String diskId, String unattendPath) throws JSONException {
        return new JSONObject()
            .put("action", "set-unattend")
            .put("diskId", diskId)
            .put("unattendPath", unattendPath);
    }

    public static final class BcdDebugConfig {
        public boolean enabled;
        public boolean bootDebug;
        public String type = "net";
        public String hostIp = "";
        public int port = 50000;
        public String key = "";
        public String busParams = "";
        public boolean dhcp = true;
        public int debugPort = 1;
        public int baudRate = 115200;
        public String targetName = "";
        public int channel = 1;
        public boolean noumex;

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("enabled", enabled);
            obj.put("bootDebug", bootDebug);
            if (type != null && !type.isEmpty()) obj.put("type", type);
            if ("net".equals(type)) {
                if (hostIp != null && !hostIp.trim().isEmpty()) obj.put("hostIp", hostIp.trim());
                if (port >= 49152 && port <= 65535) obj.put("port", port);
                if (key != null && !key.trim().isEmpty()) obj.put("key", key.trim());
                if (busParams != null && !busParams.trim().isEmpty()) obj.put("busParams", busParams.trim());
                obj.put("dhcp", dhcp);
            } else if ("serial".equals(type)) {
                if (debugPort >= 1 && debugPort <= 16) obj.put("debugPort", debugPort);
                if (baudRate >= 9600 && baudRate <= 921600) obj.put("baudRate", baudRate);
            } else if ("usb".equals(type)) {
                if (targetName != null && !targetName.trim().isEmpty()) obj.put("targetName", targetName.trim());
            } else if ("1394".equals(type)) {
                if (channel >= 0 && channel <= 62) obj.put("channel", channel);
            }
            if (noumex) obj.put("noumex", true);
            return obj;
        }

        public static String generateKdnetKey() {
            String chars = "0123456789abcdefghijklmnopqrstuvwxyz";
            java.security.SecureRandom rng = new java.security.SecureRandom();
            StringBuilder sb = new StringBuilder();
            for (int seg = 0; seg < 4; seg++) {
                if (seg > 0) sb.append('.');
                for (int i = 0; i < 6; i++) {
                    sb.append(chars.charAt(rng.nextInt(chars.length())));
                }
            }
            return sb.toString();
        }
    }

    public static JSONObject attachBuildPersonalization(
        JSONObject op,
        String unattendPath,
        String unattendXml,
        String driverPath
    ) throws JSONException {
        if (unattendPath != null && !unattendPath.isEmpty()) {
            op.put("unattendPath", unattendPath);
        } else if (unattendXml != null && !unattendXml.isEmpty()) {
            op.put("unattendXml", unattendXml);
        }
        if (driverPath != null && !driverPath.isEmpty()) {
            op.put("driverPath", driverPath);
        }
        return op;
    }

    public static JSONObject attachBuildOptions(
        JSONObject op,
        String unattendPath,
        String unattendXml,
        List<String> driverPaths,
        boolean bcdTestSigning,
        boolean bcdNoIntegrityChecks,
        BcdDebugConfig bcdDebug
    ) throws JSONException {
        attachBuildPersonalization(op, unattendPath, unattendXml, null);
        if (driverPaths != null && !driverPaths.isEmpty()) {
            JSONArray arr = new JSONArray();
            for (String p : driverPaths) {
                if (p != null && !p.trim().isEmpty()) arr.put(p.trim());
            }
            if (arr.length() > 0) op.put("driverPaths", arr);
        }
        if (bcdTestSigning) op.put("bcdTestSigning", true);
        if (bcdNoIntegrityChecks) op.put("bcdNoIntegrityChecks", true);
        if (bcdDebug != null && (bcdDebug.enabled || bcdDebug.bootDebug)) {
            op.put("bcdDebug", bcdDebug.toJson());
        }
        return op;
    }

    public static JSONObject attachUupIntegrateUpdates(JSONObject op, boolean integrateUpdates) throws JSONException {
        op.put("integrateUpdates", integrateUpdates);
        return op;
    }

    public static JSONObject catalogSearchOp(String query, int page) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "catalog-search")
            .put("query", query);
        if (page >= 1) op.put("page", page);
        return op;
    }

    public static JSONObject catalogFilesOp(String updateId) throws JSONException {
        return new JSONObject()
            .put("action", "catalog-files")
            .put("updateId", updateId);
    }

    public static JSONObject catalogDownloadOp(String updateId, String outputDir, boolean extract) throws JSONException {
        return new JSONObject()
            .put("action", "catalog-download")
            .put("updateId", updateId)
            .put("outputDir", outputDir)
            .put("extract", extract);
    }

    public static JSONObject catalogInstallDriverOp(String diskId, String updateId, boolean stageOnly) throws JSONException {
        return new JSONObject()
            .put("action", "catalog-install-driver")
            .put("diskId", diskId)
            .put("updateId", updateId)
            .put("stageOnly", stageOnly);
    }

    public static JSONObject resetSpecializeOp(String diskId) throws JSONException {
        return new JSONObject()
            .put("action", "reset-specialize")
            .put("diskId", diskId);
    }

    public static JSONObject planDiskOp(
        String sourcePath,
        int index,
        int sizeMib,
        String format,
        int sectorSize,
        boolean dataOnly
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "plan-disk")
            .put("sourcePath", sourcePath)
            .put("index", index)
            .put("sizeMib", sizeMib)
            .put("format", format)
            .put("sectorSize", sectorSize);
        if (dataOnly) op.put("dataOnly", true);
        return op;
    }

    public static JSONObject verifyDiskOp(String diskId, boolean dataOnly) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "verify-disk")
            .put("diskId", diskId);
        if (dataOnly) op.put("dataOnly", true);
        return op;
    }

    public static JSONObject uupServicingPlanOp(
        String diskId,
        String architecture,
        String catalogBuild,
        String language,
        String edition,
        boolean offline
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "uup-servicing-plan")
            .put("architecture", architecture)
            .put("language", language)
            .put("edition", edition);
        if (diskId != null && !diskId.isEmpty()) op.put("diskId", diskId);
        if (catalogBuild != null && !catalogBuild.isEmpty()) op.put("catalogBuild", catalogBuild);
        if (offline) op.put("offline", true);
        return op;
    }

    public static JSONObject bcdDisplayOrderOp(
        BcdTarget target,
        List<String> objects,
        String mode
    ) throws JSONException {
        JSONArray arr = new JSONArray();
        for (String o : objects) arr.put(o);
        JSONObject op = target.applyTo(new JSONObject()
            .put("action", "bcd-displayorder")
            .put("objects", arr));
        if (mode != null && !mode.isEmpty()) op.put("mode", mode);
        return op;
    }

    public static JSONObject bcdExportOp(BcdTarget target, String outputPath) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-export")
            .put("outputPath", outputPath));
    }

    public static JSONObject bcdImportOp(BcdTarget target, String inputPath) throws JSONException {
        return target.applyTo(new JSONObject()
            .put("action", "bcd-import")
            .put("inputPath", inputPath));
    }

    public static JSONObject exportDriverOp(
        String diskId,
        String outputDir,
        List<String> publishedNames
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "export-driver")
            .put("diskId", diskId)
            .put("outputDir", outputDir);
        if (publishedNames != null && !publishedNames.isEmpty()) {
            JSONArray arr = new JSONArray();
            for (String n : publishedNames) arr.put(n);
            op.put("publishedNames", arr);
        }
        return op;
    }

    public static JSONObject addRootDeviceOp(String diskId, String hardwareId) throws JSONException {
        return new JSONObject()
            .put("action", "add-root-device")
            .put("diskId", diskId)
            .put("hardwareId", hardwareId);
    }

    public static JSONObject listFeaturesOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "list-features").put("diskId", diskId);
    }

    public static JSONObject featureInfoOp(String diskId, String name) throws JSONException {
        return new JSONObject().put("action", "feature-info").put("diskId", diskId).put("name", name);
    }

    public static JSONObject enableFeatureOp(String diskId, String name) throws JSONException {
        return new JSONObject().put("action", "enable-feature").put("diskId", diskId).put("name", name);
    }

    public static JSONObject disableFeatureOp(String diskId, String name) throws JSONException {
        return new JSONObject().put("action", "disable-feature").put("diskId", diskId).put("name", name);
    }

    public static JSONObject listPackagesOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "list-packages").put("diskId", diskId);
    }

    public static JSONObject packageInfoOp(String diskId, String name) throws JSONException {
        return new JSONObject().put("action", "package-info").put("diskId", diskId).put("name", name);
    }

    public static JSONObject addPackageOp(String diskId, String packagePath) throws JSONException {
        return new JSONObject().put("action", "add-package").put("diskId", diskId).put("packagePath", packagePath);
    }

    public static JSONObject removePackageOp(String diskId, String name, boolean planOnly) throws JSONException {
        JSONObject op = new JSONObject().put("action", "remove-package").put("diskId", diskId).put("name", name);
        if (planOnly) op.put("planOnly", true);
        return op;
    }

    public static JSONObject capabilityInfoOp(String diskId, String name, String language) throws JSONException {
        JSONObject op = new JSONObject().put("action", "capability-info").put("diskId", diskId).put("name", name);
        if (language != null && !language.isEmpty()) op.put("language", language);
        return op;
    }

    public static JSONObject addCapabilityOp(String diskId, String name, String sourceDir) throws JSONException {
        return new JSONObject()
            .put("action", "add-capability")
            .put("diskId", diskId)
            .put("name", name)
            .put("sourceDir", sourceDir);
    }

    public static JSONObject listAppxOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "list-appx").put("diskId", diskId);
    }

    public static JSONObject addAppxOp(
        String diskId,
        String bundlePath,
        String licensePath,
        boolean skipLicense
    ) throws JSONException {
        JSONObject op = new JSONObject()
            .put("action", "add-appx")
            .put("diskId", diskId)
            .put("bundlePath", bundlePath);
        if (licensePath != null && !licensePath.isEmpty() && !skipLicense) {
            op.put("licensePath", licensePath);
        } else {
            op.put("skipLicense", true);
        }
        return op;
    }

    public static JSONObject removeAppxOp(String diskId, List<String> packages) throws JSONException {
        JSONArray arr = new JSONArray();
        for (String p : packages) arr.put(p);
        return new JSONObject().put("action", "remove-appx").put("diskId", diskId).put("packages", arr);
    }

    public static JSONObject optimizeAppxOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "optimize-appx").put("diskId", diskId);
    }

    public static JSONObject setAppxDataFileOp(String diskId, String packageName, String dataPath) throws JSONException {
        return new JSONObject()
            .put("action", "set-appx-data-file")
            .put("diskId", diskId)
            .put("packageName", packageName)
            .put("dataPath", dataPath);
    }

    public static JSONObject setNonremovableAppOp(String diskId, String packageFamily, boolean nonremovable) throws JSONException {
        return new JSONObject()
            .put("action", "set-nonremovable-app")
            .put("diskId", diskId)
            .put("packageFamily", packageFamily)
            .put("nonremovable", nonremovable);
    }

    public static JSONObject getSystemStateOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "get-system-state").put("diskId", diskId);
    }

    public static JSONObject setIntlOp(String diskId, String field, String value) throws JSONException {
        return new JSONObject()
            .put("action", "set-intl")
            .put("diskId", diskId)
            .put("field", field)
            .put("value", value);
    }

    public static JSONObject setEditionOp(String diskId, String edition, String productKey) throws JSONException {
        return new JSONObject()
            .put("action", "set-edition")
            .put("diskId", diskId)
            .put("edition", edition)
            .put("productKey", productKey);
    }

    public static JSONObject setReservedStorageOp(String diskId, boolean enabled) throws JSONException {
        return new JSONObject()
            .put("action", "set-reserved-storage")
            .put("diskId", diskId)
            .put("enabled", enabled);
    }

    public static JSONObject componentMaintenanceOp(String diskId, String mode) throws JSONException {
        return new JSONObject()
            .put("action", "component-maintenance")
            .put("diskId", diskId)
            .put("mode", mode);
    }

    public static JSONObject regListOp(String diskId, String key) throws JSONException {
        return new JSONObject()
            .put("action", "reg-list")
            .put("diskId", diskId)
            .put("key", key);
    }

    public static JSONObject regCreateKeyOp(String diskId, String key) throws JSONException {
        return new JSONObject()
            .put("action", "reg-create-key")
            .put("diskId", diskId)
            .put("key", key);
    }

    public static JSONObject regDeleteKeyOp(String diskId, String key) throws JSONException {
        return new JSONObject()
            .put("action", "reg-delete-key")
            .put("diskId", diskId)
            .put("key", key);
    }

    public static JSONObject regDeleteValueOp(String diskId, String key, String name) throws JSONException {
        return new JSONObject()
            .put("action", "reg-delete-value")
            .put("diskId", diskId)
            .put("key", key)
            .put("name", name);
    }

    public static JSONObject catalogInstallPackageOp(String diskId, String updateId) throws JSONException {
        return new JSONObject()
            .put("action", "catalog-install-package")
            .put("diskId", diskId)
            .put("updateId", updateId);
    }

    public static JSONObject setRegistryOp(
        String diskId,
        String key,
        String name,
        String valueType,
        String data
    ) throws JSONException {
        return new JSONObject()
            .put("action", "set-registry")
            .put("diskId", diskId)
            .put("key", key)
            .put("name", name)
            .put("valueType", valueType)
            .put("data", data);
    }

    public static JSONObject applyUnattendOp(String diskId, String unattendPath) throws JSONException {
        return new JSONObject()
            .put("action", "apply-unattend")
            .put("diskId", diskId)
            .put("unattendPath", unattendPath);
    }

    public static JSONObject getDefaultAssociationsOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "get-default-associations").put("diskId", diskId);
    }

    public static JSONObject importDefaultAssociationsOp(String diskId, String filePath) throws JSONException {
        return new JSONObject()
            .put("action", "import-default-associations")
            .put("diskId", diskId)
            .put("filePath", filePath);
    }

    public static JSONObject removeDefaultAssociationsOp(String diskId) throws JSONException {
        return new JSONObject().put("action", "remove-default-associations").put("diskId", diskId);
    }
}
