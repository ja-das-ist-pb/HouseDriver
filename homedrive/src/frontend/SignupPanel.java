package frontend;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.util.Arrays;
import java.net.http.HttpResponse;
import com.google.gson.Gson;
import java.util.concurrent.ExecutionException;
public class SignupPanel extends  JPanel {
    private JTextField usernameblock = new JTextField();
    private JPasswordField passblock = new JPasswordField();
    private JPasswordField confirmblock = new JPasswordField();
    private JButton eyebutton = new JButton("\uD83D\uDC41");
    private JButton eyebutton2 = new JButton("\uD83D\uDC41");
    private JButton createButton = new JButton("Create Account");
    private boolean passwordVisible = false;//隱藏
    private boolean confirmpasswordVisible = false;
    private char passwordEchoChar;
    private char confirmPasswordEchoChar;
    private final Runnable onCreateclick;
    private final java.util.function.Consumer<Boolean> onRequestStateChange;
    private final APIclient apiClient = new APIclient();
    private final Gson gson = new Gson();

    private static final int FIELD_WIDTH = 320;
    private static final int FIELD_HEIGHT = Theme.CONTROL_HEIGHT;

    public SignupPanel( Runnable onCreateclick) {
        this(onCreateclick, inProgress -> { });
    }

    public SignupPanel(
            Runnable onCreateclick,
            java.util.function.Consumer<Boolean> onRequestStateChange) {
        this.onCreateclick= onCreateclick;
        this.onRequestStateChange = onRequestStateChange;
        setBackground(Theme.PAGE_BG);
        setLayout(new GridBagLayout());

        JPanel card = new Theme.CardPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));//設計卡片排版，按照固定的指定的設計由上而下，直的
        card.setBorder(new EmptyBorder(40, 40, 40, 40));//設定卡片內距


        JLabel title = new JLabel("Create an account ");
        title.setFont(Theme.font(Font.BOLD, 26));//設定字體，粗細，大小
        title.setForeground(Theme.NAVY);//設定字體顏色
        title.setAlignmentX(Component.LEFT_ALIGNMENT);//設定對齊方式，靠左對其

        JLabel subtitle = new JLabel("Enter your details below to get started.");
        subtitle.setFont(Theme.font(Font.PLAIN, 14));//設定字體，粗細，大小
        subtitle.setForeground(Theme.TEXT_MUTED);//設定字體顏色
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);//設定對齊方式，靠左對齊

        card.add(title);
        card.add(Box.createVerticalStrut(6));
        card.add(subtitle);
        card.add(Box.createVerticalStrut(32));

        JLabel accountLabel = new JLabel("Account");
        styleLabel(accountLabel);
        card.add(accountLabel);
        card.add(Box.createVerticalStrut(6));
        //建立帳號輸入框
        styleField(usernameblock);
       // usernameblock.setToolTipText(  "<html>Set your account<br>"
               // + "Account must contain 4-20 letters and numbers."
              //  + "</html>");
        card.add(usernameblock);
        card.add(Box.createVerticalStrut(6));

        card.add(createHint("Start with a letter or number; use letters, numbers, _ or -."));
        card.add(Box.createVerticalStrut(20));

        JLabel PasswordLabel = new JLabel("Password");
        styleLabel(PasswordLabel);
        card.add(PasswordLabel);
        card.add(Box.createVerticalStrut(6));

        //password輸入框
        styleField(passblock);
       // passblock.setToolTipText("<html>Set your password<br>"+"Password must contain 8-64 letters and numbers."+ "</html>");
        passwordEchoChar = passblock.getEchoChar();//用來存遮蔽字元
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
        card.add(Box.createVerticalStrut(6));
        card.add(createHint("Up to 128 characters."));
        card.add(Box.createVerticalStrut(20));

        JLabel ConfirmLabel = new JLabel("Confirm Password");
        styleLabel(ConfirmLabel);
        card.add(ConfirmLabel);
        card.add(Box.createVerticalStrut(6));
        styleField(confirmblock);
        confirmblock.setToolTipText("Confirm your password");
        confirmPasswordEchoChar = confirmblock.getEchoChar();
        JPanel ConfirmPanel = new JPanel();
        ConfirmPanel.setLayout(new BorderLayout());

        ConfirmPanel.setPreferredSize((new Dimension(FIELD_WIDTH, FIELD_HEIGHT)));
        ConfirmPanel.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
        ConfirmPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        Theme.styleInputGroup(ConfirmPanel, confirmblock, eyebutton2);
        eyebutton2.setText("Show");
        eyebutton2.setToolTipText("Show or hide password");
        eyebutton2.addActionListener(e -> SwingUtilities.invokeLater(() ->
                eyebutton2.setText(confirmpasswordVisible ? "Hide" : "Show")));//只更新按鈕文字
        ConfirmPanel.add(confirmblock, BorderLayout.CENTER);
        ConfirmPanel.add(eyebutton2, BorderLayout.EAST);//用東南西北
        eyebutton2.addActionListener(e -> {

            confirmpasswordVisible = !confirmpasswordVisible;

            if (confirmpasswordVisible) {

                confirmblock.setEchoChar((char) 0);//EchoChar(是遮蔽字元)，取消密碼遮蔽

            } else {

                confirmblock.setEchoChar(confirmPasswordEchoChar);

            }

        });
        card.add(ConfirmPanel);
        card.add(Box.createVerticalStrut(28));



        Theme.stylePrimary(createButton);
        createButton.setPreferredSize((new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2)));
        createButton.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT + 2));
        createButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(createButton);
        createButton.addActionListener(e -> {
            handleCreate();
        });
        add(card);


    }

    private void styleLabel(JLabel Label) {
        Label.setFont(Theme.font(Font.BOLD, 13));//欄位標籤：小一級、粗體，與輸入內容區分
        Label.setForeground(Theme.TEXT);//設定字體顏色
        Label.setAlignmentX(Component.LEFT_ALIGNMENT);//設定對齊方式


    }

    private void styleField(JTextField field) {
        field.setPreferredSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
        field.setMaximumSize(new Dimension(FIELD_WIDTH, FIELD_HEIGHT));
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        //字體、圓角邊框、焦點狀態（邊框轉深藍）、游標顏色
        Theme.styleField(field);

    }


    private JLabel createHint(String text) {
        return Theme.label(text, Font.PLAIN, 12, Theme.TEXT_MUTED);
    }

    private void handleCreate() {

        String username = usernameblock.getText();

        char[] password = passblock.getPassword();
        char[] confirmword = confirmblock.getPassword();


        if (username.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Please enter your account");
            return;
        }
        if (password.length == 0) {

            JOptionPane.showMessageDialog(this, "Please enter your  password");
            return;
        }
        if (confirmword.length == 0) {

            JOptionPane.showMessageDialog(this, "Please enter your confirmword");
            return;
        }
        if (!Arrays.equals(password, confirmword)) {

            JOptionPane.showMessageDialog(
                    this,
                    "Passwords do not match!");

            return;
        }

        //依 HouseDriver API 文件：
        //帳號需以英文字母或數字開頭，只能包含英文字母、數字、_、-，長度 1~64（附錄 A.1）
        //後端會先去除帳號前後空白再檢查，因此這裡也先 trim
        String accountText = APIclient.stripLikeBackend(username);
        if (!accountText.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            JOptionPane.showMessageDialog(
                    this,
                    "<html>Account must start with a letter or number,<br>"
                            + "contain only letters, numbers, _ or -,<br>"
                            + "and be 64 characters or fewer.</html>"
            );
            return;
        }

        //密碼長度 1~128，不限字元（附錄 A.1）
        String passwordText = new String(password);
        if (APIclient.characterCount(password) > 128) {
            JOptionPane.showMessageDialog(
                    this,
                    "Password must be 128 characters or fewer."
            );
            return;
        }




        //用 Gson 產生 JSON，密碼含有引號、反斜線等字元時也不會破壞格式
        com.google.gson.JsonObject requestBody = new com.google.gson.JsonObject();
        requestBody.addProperty("username", accountText);
        requestBody.addProperty("password", passwordText);
        String jsonBody = requestBody.toString();
        createButton.setEnabled(false);
        onRequestStateChange.accept(true);

        SwingWorker<HttpResponse<String>, Void> worker =
                new SwingWorker<>() {//背景工作

                    @Override
                    protected HttpResponse<String> doInBackground() throws Exception {

                        //先以 GET /apitest 確認後端正常運作
                        apiClient.checkBackend(APIclient.getApiTestEndpoint());
                        // 在背景執行緒發送 API
                        return apiClient.signup(APIclient.endpoint("/user/register"), jsonBody);
                    }


                    @Override
                    protected void done() {

                        try {

                            // 1. 取得後端回應
                            HttpResponse<String> response = get();

                            int httpStatus = response.statusCode();
                            String responseBody = response.body();

                            System.out.println("HTTP Status: " + httpStatus);
                            System.out.println("Response Body: " + responseBody);

                            // 2. 判斷 HTTP 請求是否成功
                            if (httpStatus < 200 || httpStatus >= 300) {

                                JOptionPane.showMessageDialog(
                                        SignupPanel.this,
                                        "HTTP Error: " + httpStatus
                                );

                                return;
                            }
                            Gson gson = new Gson();

                            LoginResponse result =
                                    gson.fromJson(responseBody, LoginResponse.class);

                            // 4. 取得後端回傳的資料
                            boolean status = result.isStatus();
                            String information = result.getInformation();

                            System.out.println("Signup Status: " + status);
                            System.out.println("Information: " + information);


                            if (status) {

                                JOptionPane.showMessageDialog(
                                        SignupPanel.this,
                                        information
                                );
                                onCreateclick.run();

                            } else {

                                JOptionPane.showMessageDialog(
                                        SignupPanel.this,
                                        information
                                );
                            }

                        } catch (InterruptedException e) {

                            Thread.currentThread().interrupt();

                            JOptionPane.showMessageDialog(
                                    SignupPanel.this,
                                    "Request interrupted"
                            );

                        } catch (ExecutionException e) {

                            e.printStackTrace();

                            JOptionPane.showMessageDialog(
                                    SignupPanel.this,
                                    e.getCause() instanceof APIclient.BackendUnavailableException
                                            ? "Cannot connect to the HouseDriver server. Please make sure the backend is running."
                                            : "Network error"
                            );

                        } finally {


                            createButton.setEnabled(true);
                            onRequestStateChange.accept(false);
                        }
                    }
                };
        worker.execute();

    }
}