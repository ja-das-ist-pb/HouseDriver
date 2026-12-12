package frontend;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

public final class TransferApi {
    public static final long MAX_UPLOAD_BYTES = 100L * 1024 * 1024;
    private final String baseUrl;
    private final HttpClient client;

    public TransferApi(String baseUrl) {
        this.baseUrl = Objects.requireNonNull(baseUrl).strip().replaceAll("/+$", "");
        URI uri = URI.create(this.baseUrl);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid backend URL");
        }
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }


    public void upload(String token, Path source, String folderPath, String folderId)
            throws IOException, InterruptedException {
        if (!Files.isRegularFile(source) || !Files.isReadable(source)) {
            throw new IOException("Cannot read the selected file.");
        }
        if (Files.size(source) > MAX_UPLOAD_BYTES) {
            throw new IOException("File exceeds the 100 MiB limit.");
        }
        if (folderPath != null && folderId != null) {
            throw new IllegalArgumentException("Pass folderPath or folderId, not both.");
        }
        String endpoint = "/files/upload?filename=" + encode(source.getFileName().toString());
        if (folderId != null) endpoint += "&folder_id=" + encode(folderId);
        else if (folderPath != null) endpoint += "&folder=" + encode(folderPath);

        HttpRequest request = request(endpoint, token)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofFile(source)).build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        requireSuccess(response.statusCode(), response.body());
    }


    // 資料夾上傳（POST /files/upload-folder）：先把資料夾壓成 ZIP 暫存檔再上傳，結束後刪除暫存檔。
    // 後端限制：ZIP 最大 100 MiB、解壓後最大 500 MiB、最多 1000 個項目。
    public static final long MAX_FOLDER_UNPACKED_BYTES = 500L * 1024 * 1024;
    public static final int MAX_FOLDER_ENTRIES = 1000;

    public void uploadFolder(String token, Path folder, String destinationPath)
            throws IOException, InterruptedException {
        if (!Files.isDirectory(folder, java.nio.file.LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(folder)) {
            throw new IOException("Cannot read the selected folder.");
        }
        if (folder.getFileName() == null) {
            throw new IOException("Please choose a folder, not a whole drive.");
        }
        if (destinationPath == null || destinationPath.isBlank()) {
            throw new IllegalArgumentException("Destination folder is required.");
        }
        Path archive = Files.createTempFile("housedriver-folder-", ".zip");
        try {
            zipFolder(folder, archive);
            if (Files.size(archive) > MAX_UPLOAD_BYTES) {
                throw new IOException("Folder exceeds the 100 MiB upload limit.");
            }
            String endpoint = "/files/upload-folder?name=" + encode(folder.getFileName().toString())
                    + "&destination=" + encode(destinationPath);
            HttpRequest request = request(endpoint, token)
                    .header("Content-Type", "application/zip")
                    .POST(HttpRequest.BodyPublishers.ofFile(archive)).build();
            HttpResponse<String> response = client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 413) {
                throw new IOException("The folder is too large to upload "
                        + "(limit: 100 MiB compressed, 500 MiB in total, 1000 files and folders).");
            }
            requireSuccess(response.statusCode(), response.body());
        } finally {
            try { Files.deleteIfExists(archive); }
            catch (IOException cleanupError) { System.err.println("Could not delete temporary archive: " + cleanupError); }
        }
    }

    /**
     * ZIP 內的路徑以選取的資料夾為根（後端要求）。
     * 捷徑、符號連結與 Windows 連接點（例如「文件」裡的 My Music）不跟隨也不打包，
     * 避免把資料夾外的檔案一起上傳，或因為系統禁止讀取的連接點而整個失敗。
     */
    private static void zipFolder(Path folder, Path archive) throws IOException {
        long[] unpacked = {0};
        int[] entries = {0};
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            Files.walkFileTree(folder, new java.nio.file.SimpleFileVisitor<>() {
                @Override
                public java.nio.file.FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs)
                        throws IOException {
                    if (!dir.equals(folder)) {
                        if (attrs.isSymbolicLink() || attrs.isOther()) {
                            return java.nio.file.FileVisitResult.SKIP_SUBTREE; // 連接點 / 連結
                        }
                        addEntry(dir, true);
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException error) throws IOException {
                    throw new IOException("Cannot read \"" + folder.relativize(file) + "\" in the selected folder. "
                            + "Close any program using it, or choose another folder.", error);
                }

                @Override
                public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs)
                        throws IOException {
                    if (!attrs.isRegularFile()) {
                        return java.nio.file.FileVisitResult.CONTINUE; // 略過捷徑、裝置檔
                    }
                    unpacked[0] += attrs.size();
                    if (unpacked[0] > MAX_FOLDER_UNPACKED_BYTES) {
                        throw new IOException("Folder contents exceed the 500 MiB limit.");
                    }
                    addEntry(file, false);
                    Files.copy(file, zip);
                    zip.closeEntry();
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                private void addEntry(Path path, boolean directory) throws IOException {
                    if (++entries[0] > MAX_FOLDER_ENTRIES) {
                        throw new IOException("The folder has more than " + MAX_FOLDER_ENTRIES + " files and folders.");
                    }
                    String name = folder.relativize(path).toString().replace('\\', '/');
                    zip.putNextEntry(new java.util.zip.ZipEntry(directory ? name + "/" : name));
                    if (directory) {
                        zip.closeEntry();
                    }
                }
            });
        }
    }

    public void download(String token, String fileId, Path destination, boolean overwrite)
            throws IOException, InterruptedException {
        Path target = destination.toAbsolutePath().normalize();
        Path parent = target.getParent();
        if (parent == null || !Files.isDirectory(parent) || !Files.isWritable(parent)) {
            throw new IOException("Invalid or unwritable destination folder.");
        }
        if (Files.isDirectory(target)) throw new IOException("Destination is a directory.");
        if (!overwrite && Files.exists(target)) throw new IOException("Destination already exists.");

        HttpRequest request = request("/files/content?file_id=" + encode(fileId), token).GET().build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        Path temporary = null;
        try {
            try (InputStream input = response.body()) {
                if (!successful(response.statusCode())) {
                    requireSuccess(response.statusCode(),
                            new String(input.readNBytes(4096), StandardCharsets.UTF_8));
                }
                temporary = Files.createTempFile(parent, ".housedriver-", ".part");
                long bytes;
                try (var output = Files.newOutputStream(temporary)) {
                    bytes = input.transferTo(output);
                }
                var expected = response.headers().firstValueAsLong("Content-Length");
                if (expected.isPresent() && expected.getAsLong() != bytes) {
                    throw new IOException("Incomplete download.");
                }
            }
            if (overwrite) Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, target);
            temporary = null;
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException cleanupError) { System.err.println("Could not delete temporary download: " + cleanupError); }
            }
        }
    }

    /** PUT /files/content?file_id=：用本機檔案覆蓋雲端檔案內容（檔名不變）。需要擁有者或 Can edit。 */
    public void replaceContent(String token, String fileId, Path source)
            throws IOException, InterruptedException {
        if (fileId == null || fileId.isBlank()) {
            throw new IllegalArgumentException("File ID is required.");
        }
        if (!Files.isRegularFile(source) || !Files.isReadable(source)) {
            throw new IOException("Cannot read the selected file.");
        }
        if (Files.size(source) > MAX_UPLOAD_BYTES) {
            throw new IOException("File exceeds the 100 MiB limit.");
        }
        HttpRequest request = request("/files/content?file_id=" + encode(fileId), token)
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofFile(source)).build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        requireSuccess(response.statusCode(), response.body());
    }

    public void share(String token, String remotePath, String username, String permission)
            throws IOException, InterruptedException {
        if (remotePath == null || !remotePath.startsWith("mycloud/")) {
            throw new IllegalArgumentException("Only items in mycloud can be shared.");
        }
        if (username == null || !username.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("Invalid username.");
        }
        if (!Set.of("read", "edit", "none", "inherit").contains(permission)) {
            throw new IllegalArgumentException("Invalid permission.");
        }
        // Properly escape JSON strings; no external JSON dependency is needed for this request.
        String body = "{\"path\":" + jsonString(remotePath)
                + ",\"username\":" + jsonString(username)
                + ",\"permission\":" + jsonString(permission) + "}";
        HttpRequest request = request("/files/permissions", token)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        requireSuccess(response.statusCode(), response.body());
    }

    private HttpRequest.Builder request(String endpoint, String token) throws ApiException {
        if (token == null || token.isBlank()) throw new ApiException(401, "Missing access token");
        return HttpRequest.newBuilder(URI.create(baseUrl + endpoint))
                .timeout(Duration.ofMinutes(5)).header("Authorization", "Bearer " + token);
    }

    private static String encode(String value) {
        return URLEncoder.encode(Objects.requireNonNull(value), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String jsonString(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 32) out.append(String.format("\\u%04x", (int)c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    private static boolean successful(int status) { return status >= 200 && status < 300; }

    private static void requireSuccess(int status, String body) throws ApiException {
        if (!successful(status)) throw new ApiException(status, body);
    }

    public static final class ApiException extends IOException {
        private final int statusCode;
        public ApiException(int statusCode, String detail) {
            super("HTTP " + statusCode + ": " + detail);
            this.statusCode = statusCode;
        }
        public int statusCode() { return statusCode; }
    }
}
