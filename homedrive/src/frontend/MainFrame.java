package frontend;
import javax.swing.*;
import java.awt.*;



    public class MainFrame extends JFrame {
    private CardLayout cardLayout;
    private JPanel rightPanel;


    private final CardLayout rootLayout = new CardLayout();
    private final JPanel rootPanel = new JPanel(rootLayout);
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

        JPanel authPanel = new JPanel(new GridLayout(1, 2));
        authPanel.add(BrandPanel);

        loginPanel = new LoginPanel(() -> {
            cardLayout.show(rightPanel, "SIGNUP");
        }, this::showHome);
        SignupPanel signupPanel = new SignupPanel(() -> {
            cardLayout.show(rightPanel, "LOGIN");
        });

        rightPanel.add(loginPanel, "LOGIN");
        rightPanel.add(signupPanel, "SIGNUP");


        authPanel.add(rightPanel);

        rootPanel.add(authPanel, "AUTH");
        setContentPane(rootPanel);


        cardLayout.show(rightPanel, "LOGIN");
        rootLayout.show(rootPanel, "AUTH");

    }


    private void showHome() {
        removeHome();
        homePanel = new HomePanel(this::signOut);
        rootPanel.add(homePanel, "HOME");
        rootLayout.show(rootPanel, "HOME");
        rootPanel.revalidate();
        rootPanel.repaint();
    }


    private void signOut() {
        loginPanel.resetAfterSignOut();
        cardLayout.show(rightPanel, "LOGIN");
        rootLayout.show(rootPanel, "AUTH");
        removeHome();
        rootPanel.revalidate();
        rootPanel.repaint();
    }

    private void removeHome() {
        if (homePanel != null) {
            rootPanel.remove(homePanel);
            homePanel = null;
        }
    }
}

