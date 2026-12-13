package frontend;
import javax.swing.*;
import java.awt.*;



    public class MainFrame extends JFrame {
    private CardLayout cardLayout;
    private JPanel rightPanel;


    private final CardLayout rootLayout = new CardLayout();
    private final JPanel rootPanel = new JPanel(rootLayout);
    private final JButton backendButton = new JButton();
    private LoginPanel loginPanel;
    private HomePanel homePanel;//目前登入中的主畫面；

    public MainFrame() {//建構子

        setTitle("HomeDrive");
       setSize(1100, 700);//視窗大小
        setResizable(true);


        setExtendedState(JFrame.MAXIMIZED_BOTH);
        //setResizable(false);
        setLocationRelativeTo(null);//視窗在螢幕中間
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE); // 按 X 時整個程式結束
        BrandPanel BrandPanel = new BrandPanel();

        cardLayout = new CardLayout();
        rightPanel = new JPanel(cardLayout);
        backendButton.setFont(Theme.font(Font.PLAIN, 12));
        backendButton.setToolTipText("Change the HouseDriver server address");
        Theme.styleSecondary(backendButton);
        backendButton.addActionListener(e -> configureBackend());
        updateBackendButton();

        JPanel authPanel = new JPanel(new GridLayout(1, 2));
        authPanel.add(BrandPanel);

        loginPanel = new LoginPanel(() -> {
            cardLayout.show(rightPanel, "SIGNUP");
        }, this::showHome, inProgress -> backendButton.setEnabled(!inProgress && session == null));
        SignupPanel signupPanel = new SignupPanel(() -> {
            cardLayout.show(rightPanel, "LOGIN");
        }, inProgress -> backendButton.setEnabled(!inProgress && session == null));

        rightPanel.add(loginPanel, "LOGIN");
        rightPanel.add(signupPanel, "SIGNUP");


        authPanel.add(rightPanel);

        rootPanel.add(authPanel, "AUTH");
        JPanel appPanel = new JPanel(new BorderLayout());
        JPanel backendBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 4));
        backendBar.setBackground(Theme.SURFACE);
        backendBar.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        backendBar.add(backendButton);
        appPanel.add(backendBar, BorderLayout.NORTH);
        appPanel.add(rootPanel, BorderLayout.CENTER);
        setContentPane(appPanel);


        cardLayout.show(rightPanel, "LOGIN");
        rootLayout.show(rootPanel, "AUTH");

    }


    //目前登入中的使用者（含 Access Token）；登出後清空
    private UserSession session;
    private final APIclient apiClient = new APIclient();
    private boolean signingOut = false;//避免登出請求進行中重複觸發

    private void showHome(LoginResponse loginResult) {
        session = new UserSession(loginResult);
        backendButton.setEnabled(false);
        removeHome();
        homePanel = new HomePanel(this::signOut, session);
        rootPanel.add(homePanel, "HOME");
        rootLayout.show(rootPanel, "HOME");
        rootPanel.revalidate();
        rootPanel.repaint();
    }


    //登出：呼叫 POST /user/logout（帶 Bearer Token）撤銷目前的 Token，再回到登入畫面
    private void signOut() {
        if (signingOut) {
            return;
        }
        String token = session == null ? null : session.getAccessToken();
        if (token == null) {
            finishSignOut(null);
            return;
        }
        signingOut = true;

        SwingWorker<java.net.http.HttpResponse<String>, Void> worker = new SwingWorker<>() {
            @Override
            protected java.net.http.HttpResponse<String> doInBackground() throws Exception {
                return apiClient.logout(APIclient.getLogoutEndpoint(), token);
            }

            @Override
            protected void done() {
                String notice = null;
                try {
                    java.net.http.HttpResponse<String> response = get();
                    int httpStatus = response.statusCode();
                    System.out.println("Logout HTTP Status: " + httpStatus);

                    if (httpStatus == 401) {
                        //API 文件：Token 無效或已過期回傳 401，前端應導向登入頁（不需額外提示）
                        notice = null;
                    } else if (httpStatus < 200 || httpStatus >= 300) {
                        notice = "The server could not confirm sign-out (HTTP " + httpStatus + ").\n"
                                + "You have been signed out on this computer.";
                    } else {
                        LoginResponse result = null;
                        try {
                            result = new com.google.gson.Gson()
                                    .fromJson(response.body(), LoginResponse.class);
                        } catch (com.google.gson.JsonParseException ignored) {
                            //回應不是 JSON：視為伺服器未確認登出
                        }
                        if (result == null || !result.isStatus()) {
                            notice = "The server could not confirm sign-out.\n"
                                    + "You have been signed out on this computer.";
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    notice = "Sign-out was interrupted.\nYou have been signed out on this computer.";
                } catch (java.util.concurrent.ExecutionException | RuntimeException e) {
                    e.printStackTrace();
                    notice = "Cannot reach the server to confirm sign-out.\n"
                            + "You have been signed out on this computer.";
                } finally {
                    finishSignOut(notice);
                }
            }
        };
        worker.execute();
    }

    //不論伺服器是否確認，前端都清除登入資訊並回到登入畫面（密碼清除、帳號保留）
    private void finishSignOut(String notice) {
        session = null;
        signingOut = false;
        backendButton.setEnabled(true);
        loginPanel.resetAfterSignOut();
        cardLayout.show(rightPanel, "LOGIN");
        rootLayout.show(rootPanel, "AUTH");
        removeHome();
        rootPanel.revalidate();
        rootPanel.repaint();
        if (notice != null) {
            JOptionPane.showMessageDialog(this, notice, "Sign out", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void configureBackend() {
        String address = JOptionPane.showInputDialog(
                this,
                "Enter the server's IPv4 address (for example, 192.168.1.10).\n"
                        + "The app automatically uses http and port 8000.",
                APIclient.getServerIpv4()
        );
        if (address == null) {
            return;
        }

        try {
            APIclient.setServerIpv4(address);
            updateBackendButton();
        } catch (IllegalArgumentException | SecurityException e) {
            JOptionPane.showMessageDialog(
                    this,
                    e.getMessage(),
                    "Invalid server address",
                    JOptionPane.ERROR_MESSAGE
            );
        }
    }

    private void updateBackendButton() {
        backendButton.setText(APIclient.getServerIpv4());
    }

    private void removeHome() {
        if (homePanel != null) {
            rootPanel.remove(homePanel);
            homePanel = null;
        }
    }
}

