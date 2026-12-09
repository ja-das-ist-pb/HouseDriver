package frontend;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
public class LoginResponse

{
    private boolean status;
    private String information;

    // ===== 依 HouseDriver API 文件新增的欄位 =====
    // 註冊與登入都會回傳 user；登入成功另外回傳 access_token、token_type、expires_in
    private UserInfo user;

    @SerializedName("access_token")
    private String accessToken;

    @SerializedName("token_type")
    private String tokenType;

    @SerializedName("expires_in")
    private long expiresIn;

    public boolean isStatus() {
        return status;
    }

    public String getInformation() {
        return information;
    }

    public UserInfo getUser() {
        return user;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public String getTokenType() {
        return tokenType;
    }

    // Token 有效秒數（文件：43200 秒 = 12 小時）
    public long getExpiresIn() {
        return expiresIn;
    }

    public static class UserInfo {
        private String id;
        private String username;

        public String getId() {
            return id;
        }

        public String getUsername() {
            return username;
        }
    }
}
