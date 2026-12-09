package frontend;

import java.time.Instant;

/**
 * 目前登入中的使用者資訊（只存在記憶體中，關閉程式或登出後即消失）。
 * Access Token 由 POST /user/login 取得，登出時用來呼叫 POST /user/logout。
 */
public class UserSession {

    private final String userId;
    private final String username;
    private final String accessToken;
    private final Instant loginAt;
    private final Instant expiresAt;

    public UserSession(LoginResponse response) {
        LoginResponse.UserInfo user = response.getUser();
        this.userId = user == null ? null : user.getId();
        this.username = user == null ? null : user.getUsername();
        this.accessToken = response.getAccessToken();
        this.loginAt = Instant.now();
        this.expiresAt = loginAt.plusSeconds(response.getExpiresIn());
    }

    public String getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public Instant getLoginAt() {
        return loginAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
