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


}
