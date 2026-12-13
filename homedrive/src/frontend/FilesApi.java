package frontend;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 檔案管理相關的後端 API（列出、搜尋、新增資料夾、改名、移動、刪除）。
 * 每個請求都會帶登入後拿到的 Bearer Token。
 * 這些方法會等待網路回應，請不要直接在 Swing 的 UI 執行緒呼叫（FileBrowserPanel 已用 SwingWorker 包好）。
 */
public class FilesApi {

    // ---------- 後端回傳的資料格式（欄位名稱要跟 JSON 一樣） ----------

    public static class FileEntry {
        public String id;
        public String name;
        public String type;        // "file" 或 "folder"
        public long size;
        public String mime_type;
        public String permission;  // owner / read / edit
        public String owner;

        public boolean isFolder() {
            return "folder".equals(type);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static class SearchHit {
        public FileEntry item;
        public String path;        // 例如 mycloud/Photos/a.png
        public String parent_id;
    }

    private static class ListResponse {
        List<FileEntry> items;
    }

    private static class SearchResponse {
        List<SearchHit> items;
    }

    /** 後端回傳錯誤狀態碼時丟出，getMessage() 是可以直接顯示給使用者的文字 */
    public static class ApiException extends Exception {
        private final int status;
        private final String detail;

        public ApiException(int status, String detail) {
            super(friendly(status, detail));
            this.status = status;
            this.detail = detail;
        }

        public int getStatus() {
            return status;
        }

        /** 後端回傳的原始說明（可能是 null），用來區分同一個狀態碼的不同原因 */
        public String getDetail() {
            return detail;
        }

        private static String friendly(int status, String detail) {
            String extra = (detail == null || detail.isEmpty()) ? "" : "\n(" + detail + ")";
            switch (status) {
                case 400:
                    return "The request was not valid." + extra;
                case 401:
                    return "Your session has expired. Please sign in again.";
                case 403:
                    return "You don't have permission to do that." + extra;
                case 404:
                    return "That file or folder no longer exists.";
                case 409:
                    return "A file or folder with that name already exists.";
                default:
                    return "Server error (HTTP " + status + ")." + extra;
            }
        }
    }

    // ---------- 連線 ----------

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final Gson gson = new Gson();
    private final UserSession session;

    public FilesApi(UserSession session) {
        this.session = session;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private HttpRequest.Builder request(String pathAndQuery) {
        return HttpRequest.newBuilder()
                .uri(URI.create(APIclient.getBaseUrl() + pathAndQuery))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + session.getAccessToken());
    }

    private HttpRequest.Builder jsonRequest(String pathAndQuery) {
        return request(pathAndQuery).header("Content-Type", "application/json");
    }

    private static HttpRequest.BodyPublisher bodyOf(JsonObject json) {
        return HttpRequest.BodyPublishers.ofString(json.toString(), StandardCharsets.UTF_8);
    }

    private String send(HttpRequest request) throws IOException, InterruptedException, ApiException {
        HttpResponse<String> response = http.send(
                request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return response.body();
        }
        throw new ApiException(status, detailOf(response.body()));
    }

    /** 後端錯誤格式是 {"detail": "..."}；不是字串（例如欄位驗證錯誤）就不顯示 */
    private static String detailOf(String body) {
        try {
            JsonElement root = JsonParser.parseString(body);
            if (root.isJsonObject() && root.getAsJsonObject().has("detail")) {
                JsonElement detail = root.getAsJsonObject().get("detail");
                if (detail.isJsonPrimitive()) {
                    return detail.getAsString();
                }
            }
        } catch (RuntimeException ignored) {
            // 回應不是 JSON，當作沒有細節
        }
        return null;
    }

    // ---------- API ----------

    /** GET /files?folder=路徑：列出資料夾內容 */
    public List<FileEntry> list(String folderPath)
            throws IOException, InterruptedException, ApiException {
        String body = send(request("/files?folder=" + enc(folderPath)).GET().build());
        ListResponse parsed = gson.fromJson(body, ListResponse.class);
        return (parsed == null || parsed.items == null) ? new ArrayList<>() : parsed.items;
    }

    /** GET /files/search?query=關鍵字 */
    public List<SearchHit> search(String query)
            throws IOException, InterruptedException, ApiException {
        String body = send(request("/files/search?query=" + enc(query)).GET().build());
        SearchResponse parsed = gson.fromJson(body, SearchResponse.class);
        return (parsed == null || parsed.items == null) ? new ArrayList<>() : parsed.items;
    }

    /** POST /files/folders：在 parentPath 底下新增資料夾 */
    public void createFolder(String parentPath, String name)
            throws IOException, InterruptedException, ApiException {
        JsonObject json = new JsonObject();
        json.addProperty("parent", parentPath);
        json.addProperty("name", name);
        send(jsonRequest("/files/folders").POST(bodyOf(json)).build());
    }

    /** PUT /files/name：改名（用項目 id） */
    public void rename(String itemId, String newName)
            throws IOException, InterruptedException, ApiException {
        JsonObject json = new JsonObject();
        json.addProperty("item_id", itemId);
        json.addProperty("new_name", newName);
        send(jsonRequest("/files/name").PUT(bodyOf(json)).build());
    }

    /** PUT /files/move：移動到 destinationPath（例如 mycloud/Photos） */
    public void move(String itemId, String destinationPath)
            throws IOException, InterruptedException, ApiException {
        JsonObject json = new JsonObject();
        json.addProperty("item_id", itemId);
        json.addProperty("destination", destinationPath);
        send(jsonRequest("/files/move").PUT(bodyOf(json)).build());
    }

    /** DELETE /files?path=路徑：移到垃圾桶（注意這個 API 用路徑，不是 id） */
    public void delete(String path)
            throws IOException, InterruptedException, ApiException {
        send(request("/files?path=" + enc(path)).DELETE().build());
    }

    /** POST /files/restore：把垃圾桶最上層的項目還原到原本的資料夾（用項目 id） */
    public void restore(String itemId)
            throws IOException, InterruptedException, ApiException {
        JsonObject json = new JsonObject();
        json.addProperty("item_id", itemId);
        send(jsonRequest("/files/restore").POST(bodyOf(json)).build());
    }

    /** DELETE /files/permanent?item_id=：從垃圾桶永久刪除（含資料夾內容，無法復原） */
    public void deletePermanently(String itemId)
            throws IOException, InterruptedException, ApiException {
        send(request("/files/permanent?item_id=" + enc(itemId)).DELETE().build());
    }
}
