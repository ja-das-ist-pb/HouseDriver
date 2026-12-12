
package frontend;

import javax.swing.*;
import java.awt.*;

public class HomePanel extends JPanel {


    private final CardLayout ContentLayout = new CardLayout();
    private final JPanel ContentPanel = new JPanel();
    private  JTextField searchField;
    private final Image pageBackground;
    private final Image contentBackground;




    private static final int SIDEBAR_WIDTH = 240;
    private static final int SIDEBAR_PADDING = 16;
    private static final int TOP_BAR_HEIGHT = 64;
    private static final int NAV_BUTTON_WIDTH = SIDEBAR_WIDTH - SIDEBAR_PADDING * 2;
    private static final int NAV_BUTTON_HEIGHT = 40;
    private static final int SEARCH_WIDTH = 480;
    private static final int TOOLBAR_CONTROL_HEIGHT = 38;


    private final JPanel sideNav = new JPanel();


    private final Runnable onSignOut;

    // 檔案管理（郭惠雯）：My Cloud 與 Garbage 兩頁的內容
    private FileBrowserPanel myCloudPanel;
    private FileBrowserPanel garbagePanel;
    private FileBrowserPanel sharedPanel;

    //目前登入的使用者（頭像資訊面板使用）；單獨預覽主畫面時為 null
    private final UserSession session;



    public HomePanel() {
        this(() -> { });
    }

    public HomePanel(Runnable onSignOut) {
        this(onSignOut, null);
    }

    public HomePanel(Runnable onSignOut, UserSession session) {

        this.onSignOut = onSignOut;
        this.session = session;


        java.net.URL backgroundURL =
                getClass().getResource("/images/framepage.png");

        if (backgroundURL == null) {
            throw new IllegalStateException("找不到 framepage.png");
        }

        pageBackground = new ImageIcon(backgroundURL).getImage();



        java.net.URL contentBackgroundURL =
                getClass().getResource("/images/homegray.png");

        if (contentBackgroundURL == null) {
            throw new IllegalStateException("找不到 homegray.png");
        }

        contentBackground = new ImageIcon(contentBackgroundURL).getImage();



        this.setLayout(new BorderLayout());


        ContentPanel.setLayout(ContentLayout);
        ContentPanel.setOpaque(false);



        this.add(createHeader(), BorderLayout.NORTH);


        this.add(createSidebar(), BorderLayout.WEST);



        ContentPanel.add(
                createContent("Recent Access"),
                "RECENT"
        );

        myCloudPanel = new FileBrowserPanel("mycloud", false, session, onSignOut);
        ContentPanel.add(
                createContent("My Cloud", myCloudPanel),
                "MY_CLOUD"
        );

        sharedPanel = new FileBrowserPanel("sharewithme", true, session, onSignOut);
        ContentPanel.add(
                createContent("Shared with me", sharedPanel),
                "SHARED"
        );

        garbagePanel = new FileBrowserPanel("garbage", true, session, onSignOut);
        ContentPanel.add(
                createContent("Garbage Content", garbagePanel),
                "GARBAGE"
        );

        this.add(ContentPanel, BorderLayout.CENTER);



        // 登入後直接進入 My Cloud（Recent Access 頁面保留，但不再當預設頁）
        ContentLayout.show(ContentPanel, "MY_CLOUD");
    }





    private JPanel createHeader() {


        JPanel header = new JPanel(new BorderLayout());

        header.setOpaque(true);
        header.setBackground(Theme.SURFACE);
        header.setPreferredSize(new Dimension(0, TOP_BAR_HEIGHT));
        header.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.DIVIDER));

        int controlGap = (TOP_BAR_HEIGHT - TOOLBAR_CONTROL_HEIGHT) / 2;

        JPanel brandArea = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        brandArea.setOpaque(false);
        brandArea.setPreferredSize(new Dimension(SIDEBAR_WIDTH, TOP_BAR_HEIGHT));
        brandArea.setBorder(BorderFactory.createEmptyBorder(0, SIDEBAR_PADDING + 8, 0, 0));
        JLabel brand = new JLabel("HomeDrive");
        brand.setFont(Theme.font(Font.BOLD, 19));
        brand.setForeground(Theme.NAVY);
        brand.setPreferredSize(new Dimension(SIDEBAR_WIDTH - SIDEBAR_PADDING - 8, TOP_BAR_HEIGHT));
        brandArea.add(brand);


        JPanel searchArea = new JPanel();
        searchArea.setLayout(new BoxLayout(searchArea, BoxLayout.X_AXIS));
        searchArea.setOpaque(false);
        searchArea.setBorder(BorderFactory.createEmptyBorder(controlGap, 16, controlGap, 16));

        JPanel userArea = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, controlGap));
        userArea.setOpaque(false);
        userArea.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 16));

        // 使用者頭像
        JLabel person = new JLabel(
                loadHiDpiIcon("person.png", 34, 34)
        );
        person.setToolTipText("Account");
        // 點擊頭像：在下方展開使用者資訊面板
        AccountPopover.attach(person, session);

        // 搜尋框
        JPanel searchBox = createSearchBox();

        // 搜尋按鈕
        JButton searchButton = createTextButton(
                "Search", 88, TOOLBAR_CONTROL_HEIGHT
        );
        Theme.styleSecondary(searchButton);

        // My Cloud
        JButton myCloudButton = createNavButton("My Cloud");

        // Share with me
        JButton sharedButton = createNavButton("Shared with me");

        // Garbage Content
        JButton garbageButton = createNavButton("Garbage Content");

        // Sign out
        JButton signOutButton = createTextButton(
                "Sign out", 92, TOOLBAR_CONTROL_HEIGHT
        );
        Theme.styleSecondary(signOutButton);
        signOutButton.setFont(Theme.font(Font.BOLD, 13));




        searchArea.add(searchBox);
        searchArea.add(Box.createHorizontalStrut(8));
        searchArea.add(searchButton);
        searchArea.add(Box.createHorizontalGlue());
        userArea.add(person);
        userArea.add(signOutButton);
        header.add(brandArea, BorderLayout.WEST);
        header.add(searchArea, BorderLayout.CENTER);
        header.add(userArea, BorderLayout.EAST);


        sideNav.add(myCloudButton);
        sideNav.add(Box.createVerticalStrut(4));
        sideNav.add(sharedButton);
        sideNav.add(Box.createVerticalStrut(4));
        sideNav.add(garbageButton);



        myCloudButton.addActionListener(e -> {
            ContentLayout.show(ContentPanel, "MY_CLOUD");
            myCloudPanel.refresh();
        });

        sharedButton.addActionListener(e -> {
            ContentLayout.show(ContentPanel, "SHARED");
            sharedPanel.refresh();
        });

        garbageButton.addActionListener(e -> {
            ContentLayout.show(ContentPanel, "GARBAGE");
            garbagePanel.refresh();
        });


        signOutButton.addActionListener(e -> {
            int choice = JOptionPane.showConfirmDialog(
                    HomePanel.this,
                    "Are you sure you want to sign out?",
                    "Sign out",
                    JOptionPane.YES_NO_OPTION
            );
            if (choice == JOptionPane.YES_OPTION) {
                onSignOut.run();
            }
        });


        JButton[] navButtons = {myCloudButton, sharedButton, garbageButton};
        for (JButton navButton : navButtons) {
            navButton.addActionListener(e -> {
                for (JButton other : navButtons) {
                    Theme.setNavActive(other, other == navButton);
                }
            });
        }
        // 預設頁是 My Cloud，側邊欄一開始就標示 My Cloud
        Theme.setNavActive(myCloudButton, true);


        // 搜尋：切到 My Cloud 並顯示搜尋結果（郭惠雯）
        Runnable doSearch = () -> {
            ContentLayout.show(ContentPanel, "MY_CLOUD");
            for (JButton other : navButtons) {
                Theme.setNavActive(other, other == myCloudButton);
            }
            myCloudPanel.search(searchField.getText());
        };
        searchButton.addActionListener(e -> doSearch.run());
        searchField.addActionListener(e -> doSearch.run());

        return header;
    }


    private JPanel createSearchBox() {

        JPanel searchBox = new JPanel(new BorderLayout());
        searchBox.setOpaque(false);


        searchField = new JTextField() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getText().isEmpty() && !isFocusOwner()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    Theme.applyDesktopTextHints(g2);
                    g2.setColor(Theme.TEXT_MUTED);
                    g2.setFont(getFont());
                    Insets insets = getInsets();
                    FontMetrics metrics = g2.getFontMetrics();
                    int baseline = (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
                    g2.drawString("Search files", insets.left, baseline);
                    g2.dispose();
                }
            }
        };


        Theme.styleInputGroup(searchBox, searchField, null, Theme.SEARCH_BG);

        searchBox.add(searchField, BorderLayout.CENTER);

        searchBox.setPreferredSize(new Dimension(SEARCH_WIDTH, TOOLBAR_CONTROL_HEIGHT));
        searchBox.setMaximumSize(new Dimension(SEARCH_WIDTH, TOOLBAR_CONTROL_HEIGHT));
        searchBox.setMinimumSize(new Dimension(160, TOOLBAR_CONTROL_HEIGHT));

        return searchBox;
    }


    //  NEW


    private JPanel createNewAction() {

        JPanel panel = new JPanel(new BorderLayout());

        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setMaximumSize(new Dimension(NAV_BUTTON_WIDTH, NAV_BUTTON_HEIGHT));

        JButton newButton = createTextButton(
                "New", NAV_BUTTON_WIDTH, NAV_BUTTON_HEIGHT
        );

        Theme.styleAccent(newButton);
        newButton.setToolTipText("Create new");

        // NEW 選單（依「新增選單」設計稿）：New folder / Upload a file / Upload a folder
        newButton.addActionListener(e -> {
            ActionMenu menu = new ActionMenu(ActionMenu.NEW_BG);
            menu.addAction("menu_new_folder", "New folder", () -> {
                ContentLayout.show(ContentPanel, "MY_CLOUD");
                myCloudPanel.promptNewFolder();
            });
            menu.addAction("menu_upload_file", "Upload a file", () -> {
                ContentLayout.show(ContentPanel, "MY_CLOUD");
                myCloudPanel.promptUpload();
            });
            menu.addAction("menu_upload_folder", "Upload a folder", () -> {
                ContentLayout.show(ContentPanel, "MY_CLOUD");
                myCloudPanel.promptUploadFolder();
            });
            menu.show(newButton, 0, newButton.getHeight() + 4);
        });

        panel.add(newButton, BorderLayout.CENTER);

        return panel;
    }




    private JPanel createSidebar() {

        JPanel sidebar = new JPanel();
        sidebar.setLayout(new BoxLayout(sidebar, BoxLayout.Y_AXIS));
        sidebar.setOpaque(true);
        sidebar.setBackground(Theme.SURFACE);
        sidebar.setPreferredSize(new Dimension(SIDEBAR_WIDTH, 0));
        sidebar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.DIVIDER),
                BorderFactory.createEmptyBorder(20, SIDEBAR_PADDING, 20, SIDEBAR_PADDING - 1)
        ));

        sideNav.setLayout(new BoxLayout(sideNav, BoxLayout.Y_AXIS));
        sideNav.setOpaque(false);
        sideNav.setAlignmentX(Component.LEFT_ALIGNMENT);

        sidebar.add(createNewAction());
        sidebar.add(Box.createVerticalStrut(20));
        sidebar.add(sideNav);
        sidebar.add(Box.createVerticalGlue());

        return sidebar;
    }




    private JButton createTextButton(
            String text,
            int width,
            int height
    ) {

        JButton button = new JButton(text);

        Dimension size = new Dimension(width, height);
        button.setPreferredSize(size);
        button.setMaximumSize(size);
        button.setMargin(new Insets(0, 0, 0, 0));

        return button;
    }




    private JButton createNavButton(String text) {

        JButton button = createTextButton(
                text, NAV_BUTTON_WIDTH, NAV_BUTTON_HEIGHT
        );
        Theme.styleNav(button);
        button.setAlignmentX(Component.LEFT_ALIGNMENT);

        return button;
    }



    private Icon loadHiDpiIcon(
            String filename,
            int logicalWidth,
            int logicalHeight
    ) {

        java.net.URL imageURL =
                getClass().getResource("/images/" + filename);

        if (imageURL == null) {
            throw new IllegalStateException(
                    "找不到圖片：" + filename
            );
        }

        // 保留 PNG 原始解析度
        ImageIcon originalIcon = new ImageIcon(imageURL);

        Image image = originalIcon.getImage();

        int originalWidth = originalIcon.getIconWidth();
        int originalHeight = originalIcon.getIconHeight();

        if (originalWidth <= 0 || originalHeight <= 0) {
            throw new IllegalStateException(
                    "圖片無法正常讀取：" + filename
            );
        }


        double scale = Math.min(
                (double) logicalWidth / originalWidth,
                (double) logicalHeight / originalHeight
        );

        int drawWidth = (int) Math.round(originalWidth * scale);
        int drawHeight = (int) Math.round(originalHeight * scale);



        return new Icon() {

            @Override
            public int getIconWidth() {
                return logicalWidth;
            }

            @Override
            public int getIconHeight() {
                return logicalHeight;
            }

            @Override
            public void paintIcon(
                    Component component,
                    Graphics g,
                    int x,
                    int y
            ) {

                Graphics2D g2 = (Graphics2D) g.create();


                g2.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC
                );

                g2.setRenderingHint(
                        RenderingHints.KEY_RENDERING,
                        RenderingHints.VALUE_RENDER_QUALITY
                );


                int drawX = x + (logicalWidth - drawWidth) / 2;
                int drawY = y + (logicalHeight - drawHeight) / 2;

                g2.drawImage(
                        image,
                        drawX,
                        drawY,
                        drawWidth,
                        drawHeight,
                        component
                );

                g2.dispose();
            }
        };
    }




    @Override
    protected void paintComponent(Graphics g) {

        super.paintComponent(g);//自動呼叫父類別 JPanel 原本的繪製流程。

        g.drawImage(//更改繪製
                pageBackground,
                0,
                0,
                getWidth(),
                getHeight(),
                this
        );
    }




    // 沒有內容的頁面（例如 Recent Access）用這個，維持原本的樣子
    private JPanel createContent(String title) {
        return createContent(title, null);
    }

    // body：要放進灰色卡片裡的內容（例如檔案清單）；沒有內容就傳 null
    private JPanel createContent(String title, JComponent body) {//傳進來的四個動態葉面，個別在建立卡片

        JPanel panel = new JPanel(null) {

            // 灰色卡片在這個面板裡的位置（畫背景與放置內容共用同一個計算）
            private Rectangle cardBounds() {
                int imageWidth = contentBackground.getWidth(this);
                int imageHeight = contentBackground.getHeight(this);

                if (imageWidth <= 0 || imageHeight <= 0) {
                    return null;
                }

                double scale = Math.min(
                        (getWidth() * 0.9) / imageWidth,
                        (getHeight() - 40.0) / imageHeight
                );

                int drawWidth = (int) (imageWidth * scale);
                int drawHeight = (int) (imageHeight * scale);

                if (body != null) {
                    // 有檔案清單的頁面：卡片填滿可用高度，一次能看到更多列
                    drawWidth = (int) (getWidth() * 0.9);
                    drawHeight = Math.max(drawHeight, getHeight() - 40);
                }

                return new Rectangle((getWidth() - drawWidth) / 2, 20, drawWidth, drawHeight);
            }

            // 九宮格縮放：四個圓角維持原圖比例，只拉伸中間，卡片變高也不會變形
            private void drawCard(Graphics2D g2, Rectangle card) {
                int iw = contentBackground.getWidth(this);
                int ih = contentBackground.getHeight(this);
                int src = 80; // 原圖圓角約 65px，取 80px 當角落
                int dst = (int) Math.round(src * (double) card.width / iw);
                int[] sx = {0, src, iw - src, iw};
                int[] sy = {0, src, ih - src, ih};
                int[] dx = {card.x, card.x + dst, card.x + card.width - dst, card.x + card.width};
                int[] dy = {card.y, card.y + dst, card.y + card.height - dst, card.y + card.height};
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                for (int r = 0; r < 3; r++) {
                    for (int c = 0; c < 3; c++) {
                        g2.drawImage(contentBackground,
                                dx[c], dy[r], dx[c + 1], dy[r + 1],
                                sx[c], sy[r], sx[c + 1], sy[r + 1], this);
                    }
                }
            }

            @Override
            public void doLayout() {
                if (body == null) {
                    return;
                }
                Rectangle card = cardBounds();
                if (card == null) {
                    return;
                }
                // 內容放在標題下方、卡片範圍內
                body.setBounds(
                        card.x + 24,
                        card.y + 72,
                        Math.max(0, card.width - 48),
                        Math.max(0, card.height - 96)
                );
            }

            @Override
            protected void paintComponent(Graphics g) {

                super.paintComponent(g);

                Rectangle card = cardBounds();
                if (card == null) {
                    return;
                }

                Graphics2D g2 = (Graphics2D) g.create();

                if (body != null) {
                    drawCard(g2, card);
                } else {
                    g2.drawImage(
                            contentBackground,
                            card.x,
                            card.y,
                            card.width,
                            card.height,
                            this
                    );
                }

                g2.setColor(new Color(51, 65, 85));
                g2.setFont(new Font("SansSerif", Font.BOLD, 25));

                FontMetrics metrics = g2.getFontMetrics();

                g2.drawString(
                        title,
                        card.x + 32,
                        card.y + 24 + metrics.getAscent()
                );

                g2.dispose();
            }
        };

        panel.setOpaque(false);

        if (body != null) {
            panel.add(body);
        }

        return panel;
    }


    public static void main(String[] args) {

        SwingUtilities.invokeLater(() -> {

            JFrame frame = new JFrame("HomeDrive Preview");

            HomePanel homePanel = new HomePanel();

            homePanel.setPreferredSize(
                    new Dimension(1440, 830)
            );

            frame.setContentPane(homePanel);

            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

            frame.setResizable(false);

            frame.setVisible(true);
        });
    }
}
