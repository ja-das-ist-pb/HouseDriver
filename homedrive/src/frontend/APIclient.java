package frontend;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;//匯入Http
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import  java.time.Duration;
import java.nio.charset.StandardCharsets;
//記得URI網址
public class APIclient {
    private HttpResponse<String> sendPostRequest(
            String endpoint,
            String jsonBody) throws IOException, InterruptedException {
             HttpRequest request = createPostRequest(endpoint, jsonBody);

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );
        return  response;
    }

     private    final HttpClient httpClient;//	負責發送及接收 HTTP 通訊

     public  APIclient(){


         httpClient = HttpClient.newBuilder()//建立設定器
                 .connectTimeout(Duration.ofSeconds(10))
                 .build();//建立通訊工具

     }
    private HttpRequest createPostRequest(
            String endpoint,
            String jsonBody) {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(endpoint)).timeout(Duration.ofSeconds(10)).
                header("Content-Type","application/json").header("Accept","application/json").POST(HttpRequest.BodyPublishers.ofString(jsonBody,   StandardCharsets.UTF_8)).build();
        return request;
    }
    public HttpResponse<String> login(//回傳
            String endpoint,
            String jsonBody) throws IOException, InterruptedException {

        return sendPostRequest(endpoint, jsonBody);
    }

    public HttpResponse<String> signup(//回傳
                                      String endpoint,
                                      String jsonBody) throws IOException, InterruptedException {

        return sendPostRequest(endpoint, jsonBody);
    }

    // ==============================
    // API Test 與登出（依 HouseDriver API 文件）
    // ==============================

    // 後端位址：依 README，後端以 uvicorn 啟動於 127.0.0.1:8000
    public static final String BASE_URL = "http://127.0.0.1:8000";
    public static final String APITEST_ENDPOINT = BASE_URL + "/apitest";   // GET，不需登入
    public static final String LOGOUT_ENDPOINT = BASE_URL + "/user/logout"; // POST，需要 Bearer Token

    /**
     * 與後端 Python str.strip() 相同的去除前後空白：
     * 除了一般空白，也包含全形空白（U+3000）、不換行空白（U+00A0）等 Unicode 空白。
     */
    public static String stripLikeBackend(String text) {
        return text.replaceAll("^[\\s\\p{Z}\\u0085\\u001C-\\u001F]+|[\\s\\p{Z}\\u0085\\u001C-\\u001F]+$", "");
    }

    /** 以「字元」計算長度（與後端相同；emoji 等字元算 1 個，而不是 2 個）。 */
    public static int characterCount(char[] text) {
        return Character.codePointCount(text, 0, text.length);
    }

    // 後端沒有回應或回應不正確時使用，讓畫面顯示「無法連線到伺服器」而不是一般網路錯誤
    public static class BackendUnavailableException extends Exception {
        public BackendUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * GET /apitest：確認後端正常運作。
     * 預期回應 {"status": "backend working"}；其他情況一律視為後端無法使用。
     */
    public void checkBackend(String endpoint) throws BackendUnavailableException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
        } catch (IOException e) {
            throw new BackendUnavailableException("Cannot reach backend", e);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new BackendUnavailableException(
                    "API test returned HTTP " + response.statusCode(), null);
        }
        try {
            com.google.gson.JsonObject body =
                    com.google.gson.JsonParser.parseString(response.body()).getAsJsonObject();
            if (!body.has("status") || !"backend working".equals(body.get("status").getAsString())) {
                throw new BackendUnavailableException("Unexpected API test response", null);
            }
        } catch (RuntimeException e) {
            throw new BackendUnavailableException("Unexpected API test response", e);
        }
    }

    /**
     * POST /user/logout：撤銷目前使用的 Access Token。
     * 標頭帶 Authorization: Bearer &lt;access_token&gt;，沒有 Body。
     */
    public HttpResponse<String> logout(
            String endpoint,
            String accessToken) throws IOException, InterruptedException {

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );
    }


}
