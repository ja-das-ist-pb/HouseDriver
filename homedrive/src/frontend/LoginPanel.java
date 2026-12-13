package frontend;
//登入畫面面板
//保持這樣就可以使用三個套件的全部功能，但不包含子套件
import javax.swing.*;	//swing 套件中的類別
import javax.swing.border.*;	//border 子套件中的類別，幫元件增加內距（Padding），外框
import java.awt.*;//awt的套件
import java.net.http.HttpResponse;
import com.google.gson.Gson;
import java.util.concurrent.ExecutionException;
public class LoginPanel extends JPanel {
    private final APIclient apiClient = new APIclient();
    private JTextField usernameblock = new JTextField();
    private JPasswordField passblock = new JPasswordField();
    private JButton eyebutton = new JButton("\uD83D\uDC41");
    private JButton loginButton = new JButton("Login");
    private JButton registerButton = new JButton("Sign up");
    private boolean passwordVisible = false;
    private char passwordEchoChar;


    private static final int FIELD_WIDTH = 320;
    private static final int FIELD_HEIGHT = Theme.CONTROL_HEIGHT;


    //登入成功後要執行的動作（由 MainFrame 傳入：保存登入資訊並切換到主畫面）
    private final java.util.function.Consumer<LoginResponse> onLoginSuccess;
    private final java.util.function.Consumer<Boolean> onRequestStateChange;

    public LoginPanel(Runnable onRegisterClick) {
        this(onRegisterClick, result -> { }, inProgress -> { });
    }

    public LoginPanel(Runnable onRegisterClick, java.util.function.Consumer<LoginResponse> onLoginSuccess) {
        this(onRegisterClick, onLoginSuccess, inProgress -> { });
    }

    public LoginPanel(
            Runnable onRegisterClick,
            java.util.function.Consumer<LoginResponse> onLoginSuccess,
            java.util.function.Consumer<Boolean> onRequestStateChange) {
        this.onLoginSuccess = onLoginSuccess;
        this.onRequestStateChange = onRequestStateChange;
        setBackground(Theme.PAGE_BG);
        setLayout(new GridBagLayout());

        JPanel card = new Theme.CardPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(40, 40, 40, 40));//設定卡片內距



        //主標題
        JLabel title = new JLabel("Welcome Back ");
        title.setFont(Theme.font(Font.BOLD, 26));//設定字體，粗細，大小
        title.setForeground(Theme.NAVY);//設定字體顏色
        title.setAlignmentX(Component.LEFT_ALIGNMENT);//設定對齊方式，靠左對其

        //次標
        JLabel subtitle = new JLabel("Log in to HomeDrive to manage your files");
        subtitle.setFont(Theme.font(Font.PLAIN, 14));//設定字體，粗細，大小
        subtitle.setForeground(Theme.TEXT_MUTED);//設定字體顏色
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);//設定對齊方式，靠左對齊
        //
        card.add(title);
        card.add(Box.createVerticalStrut(6));
        card.add(subtitle);
        card.add(Box.createVerticalStrut(32));

        //Account標籤
        JLabel accountLabel = new JLabel("Account");
        styleLabel(accountLabel);
        card.add(accountLabel);
        card.add(Box.createVerticalStrut(6));
        //建立帳號輸入框
        styleField(usernameblock);
        usernameblock.setToolTipText("Enter your account");
        card.add(usernameblock);
        card.add(Box.createVerticalStrut(20));

        //password標籤
        JLabel PasswordLabel = new JLabel("Password");
        styleLabel(PasswordLabel);
        card.add(PasswordLabel);
        card.add(Box.createVerticalStrut(6));

        //password輸入框
        styleField(passblock);
        passwordEchoChar = passblock.getEchoChar();
        passblock.setToolTipText("Enter your password");


        JPanel passwordpanel = new JPanel();//方便把密碼輸入與顯示按鈕放進去，變成容器
        passwordpanel.setLayout(new BorderLayout());

        passwordpanel.setPreferredSize((new Dimension(FIELD_WIDTH, FIELD_HEIGHT)));
        passwordpanel.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
        passwordpanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        Theme.styleInputGroup(passwordpanel, passblock, eyebutton);
        eyebutton.setText("Show");
        eyebutton.setToolTipText("Show or hide password");
        eyebutton.addActionListener(e -> SwingUtilities.invokeLater(() ->
                eyebutton.setText(passwordVisible ? "Hide" : "Show")));


        passwordpanel.add(passblock, BorderLayout.CENTER);
        passwordpanel.add(eyebutton, BorderLayout.EAST);//用東南西北

        eyebutton.addActionListener(e -> {

            passwordVisible = !passwordVisible;

            if (passwordVisible) {

                passblock.setEchoChar((char) 0);//EchoChar(是遮蔽字元)，取消密碼遮蔽

            } else {

                passblock.setEchoChar(passwordEchoChar);

            }
        });
        card.add(passwordpanel);
        card.add(Box.createVerticalStrut(28));



        Theme.stylePrimary(loginButton);
        loginButton.setPreferredSize((new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2)));
        loginButton.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2));
        loginButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(loginButton);
        loginButton.addActionListener(e -> {
            handleLogin();
        });
        card.add(Box.createVerticalStrut(24));


        card.add(Theme.divider(FIELD_WIDTH));
        card.add(Box.createVerticalStrut(20));
        JLabel registerHint = Theme.label(
                "New to HomeDrive?", Font.PLAIN, 13, Theme.TEXT_MUTED);
        card.add(registerHint);
        card.add(Box.createVerticalStrut(8));

        //register
        Theme.styleSecondary(registerButton);
        registerButton.setPreferredSize((new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2)));
        registerButton.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2));
        registerButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(registerButton);
        registerButton.addActionListener(e -> {

            onRegisterClick.run();

        });
        add(card);


    }

    private void handleLogin() {

        String username = usernameblock.getText();

        char[] password = passblock.getPassword();
        if (username.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Please enter your account");
            return;
        }
        if (password.length == 0) {

            JOptionPane.showMessageDialog(this, "Please enter your  password");
            return;
        }
        //API 文件附錄 A.1：username 1~64 字元、password 1~128 字元（超過會回傳 422）
        //後端會去除帳號前後空白；登入時帳號大小寫敏感，因此保留使用者輸入的大小寫
        String accountText = APIclient.stripLikeBackend(username);
        if (accountText.isEmpty()) {//只輸入全形空白等情況
            JOptionPane.showMessageDialog(this, "Please enter your account");
            return;
        }
        if (accountText.codePointCount(0, accountText.length()) > 64) {
            JOptionPane.showMessageDialog(this, "Account must be 64 characters or fewer.");
            return;
        }
        if (APIclient.characterCount(password) > 128) {
            JOptionPane.showMessageDialog(this, "Password must be 128 characters or fewer.");
            return;
        }
        String passwordText = new String(password);


        //用 Gson 產生 JSON，帳號或密碼含有引號、反斜線時也不會破壞格式
        com.google.gson.JsonObject requestBody = new com.google.gson.JsonObject();
        requestBody.addProperty("username", accountText);
        requestBody.addProperty("password", passwordText);
        String jsonBody = requestBody.toString();
        loginButton.setEnabled(false);
        onRequestStateChange.accept(true);

        SwingWorker<HttpResponse<String>, Void> worker =
                new SwingWorker<>() {

                    @Override
                    protected HttpResponse<String> doInBackground() throws Exception {

                        //先以 GET /apitest 確認後端正常運作
                        apiClient.checkBackend(APIclient.getApiTestEndpoint());
                        return apiClient.login(APIclient.endpoint("/user/login"), jsonBody);
                    }

                    @Override
                    protected void done() {

                        try {


                            HttpResponse<String> response = get();

                            int httpStatus = response.statusCode();
                            String responseBody = response.body();

                            System.out.println("HTTP Status: " + httpStatus);
                            //Access Token 屬於登入憑證，印到主控台前先遮蔽
                            System.out.println("Response Body: " + responseBody.replaceAll(
                                    "(\"access_token\"\\s*:\\s*\")[^\"]*\"", "$1***\""));


                            if (httpStatus < 200 || httpStatus >= 300) {

                                JOptionPane.showMessageDialog(
                                        LoginPanel.this,
                                        "HTTP Error: " + httpStatus
                                );

                                return;
                            }


                            Gson gson = new Gson();

                            LoginResponse result =
                                    gson.fromJson(responseBody, LoginResponse.class);


                            boolean status = result.isStatus();
                            String information = result.getInformation();

                            System.out.println("Login Status: " + status);
                            System.out.println("Information: " + information);


                            if (status) {

                                //登入成功必須取得 Access Token，之後登出要用
                                String token = result.getAccessToken();
                                if (token == null || token.isBlank()) {
                                    JOptionPane.showMessageDialog(
                                            LoginPanel.this,
                                            "Login failed: the server did not return an access token."
                                    );
                                    return;
                                }

                                JOptionPane.showMessageDialog(
                                        LoginPanel.this,
                                        information
                                );

                                onLoginSuccess.accept(result);

                            } else {

                                JOptionPane.showMessageDialog(
                                        LoginPanel.this,
                                        information
                                );
                            }

                        } catch (InterruptedException e) {

                            Thread.currentThread().interrupt();

                            JOptionPane.showMessageDialog(
                                    LoginPanel.this,
                                    "Request interrupted"
                            );

                        } catch (ExecutionException e) {

                            e.printStackTrace();

                            JOptionPane.showMessageDialog(
                                    LoginPanel.this,
                                    e.getCause() instanceof APIclient.BackendUnavailableException
                                            ? "Cannot connect to the HouseDriver server. Please make sure the backend is running."
                                            : "Network error"
                            );

                        } finally {


                            loginButton.setEnabled(true);
                            onRequestStateChange.accept(false);
                        }
                    }
                };
        worker.execute();
        System.out.println("Username: " + username);
        System.out.println("Password length: " + password.length);


    }

    public void resetAfterSignOut() {
        passblock.setText("");
        passwordVisible = false;
        passblock.setEchoChar(passwordEchoChar);
        eyebutton.setText("Show");
    }

        private void styleLabel(JLabel Label) {
            Label.setFont(Theme.font(Font.BOLD, 13));
            Label.setForeground(Theme.TEXT);
            Label.setAlignmentX(Component.LEFT_ALIGNMENT);


        }

        private void styleField(JTextField field) {
            field.setPreferredSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
            field.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
            field.setAlignmentX(Component.LEFT_ALIGNMENT);

            Theme.styleField(field);
        }



    }


