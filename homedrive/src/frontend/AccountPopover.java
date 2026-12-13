package frontend;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 點擊人物頭像後，在頭像下方展開的使用者資訊面板。
 * 顯示：帳號名稱、登入時間、Token 到期時間、伺服器連線狀態（開啟時呼叫 GET /apitest）。
 * 再點一次頭像、點面板以外的地方或按 Esc 會關閉。
 */
public class AccountPopover {

    private static final int CARD_WIDTH = 280;
    private static final int PADDING_X = 18;
    private static final int CONTENT_WIDTH = CARD_WIDTH - PADDING_X * 2;
    private static final int KEY_WIDTH = 120;
    private static final int GAP_BELOW_HEADER = 8;
    private static final int RIGHT_MARGIN = 16;   // 與 Sign out 按鈕右緣對齊

    private final JComponent anchor;
    private final UserSession session;
    private static final APIclient apiClient = new APIclient();//所有面板共用一個連線工具

    private JComponent card;
    private JLayeredPane layer;
    private AWTEventListener outsideListener;
    private Window ownerWindow;                 //頭像所在的主視窗
    private WindowFocusListener focusListener;  //主視窗失去焦點（點到程式外）時關閉

    private AccountPopover(JComponent anchor, UserSession session) {
        this.anchor = anchor;
        this.session = session;
    }

    /** 讓頭像可以點擊並開關資訊面板。 */
    public static void attach(JComponent anchor, UserSession session) {
        AccountPopover popover = new AccountPopover(anchor, session);
        anchor.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        anchor.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    popover.toggle();
                }
            }
        });
        // 頭像不再顯示（例如登出後主畫面被移除）時自動關閉
        anchor.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !anchor.isShowing()) {
                popover.hide();
            }
        });
    }

    private boolean isOpen() {
        return card != null;
    }

    private void toggle() {
        if (isOpen()) {
            hide();
        } else {
            show();
        }
    }

    private void show() {
        JRootPane rootPane = SwingUtilities.getRootPane(anchor);
        if (rootPane == null) {
            return;
        }
        layer = rootPane.getLayeredPane();

        JLabel serverValue = valueLabel("Checking…", Theme.TEXT_MUTED);
        card = buildCard(serverValue);

        Dimension size = card.getPreferredSize();
        Container userArea = anchor.getParent();
        Container header = userArea.getParent();
        Rectangle area = SwingUtilities.convertRectangle(header, userArea.getBounds(), layer);
        Rectangle bar = SwingUtilities.convertRectangle(header.getParent(), header.getBounds(), layer);
        // 右緣對齊工具列最右邊的元件（Sign out 按鈕）
        int right = area.x + area.width - RIGHT_MARGIN;
        if (userArea.getComponentCount() > 0) {
            Component last = userArea.getComponent(userArea.getComponentCount() - 1);
            Rectangle lastBounds = SwingUtilities.convertRectangle(userArea, last.getBounds(), layer);
            right = lastBounds.x + lastBounds.width;
        }
        int x = right - size.width;
        int y = bar.y + bar.height + GAP_BELOW_HEADER;
        card.setBounds(Math.max(8, x), y, size.width, size.height);

        layer.add(card, JLayeredPane.POPUP_LAYER);
        layer.revalidate();
        layer.repaint();

        installCloseListeners();
        checkServer(card, serverValue);
    }

    private void hide() {
        if (!isOpen()) {
            return;
        }
        Toolkit.getDefaultToolkit().removeAWTEventListener(outsideListener);
        outsideListener = null;
        if (ownerWindow != null) {
            ownerWindow.removeWindowFocusListener(focusListener);
        }
        ownerWindow = null;
        focusListener = null;
        Rectangle bounds = card.getBounds();
        layer.remove(card);
        layer.repaint(bounds.x, bounds.y, bounds.width, bounds.height);
        card = null;
    }

    // 點面板以外的地方（頭像除外，頭像自己會切換）或按 Esc 時關閉
    private void installCloseListeners() {
        outsideListener = event -> {
            if (!isOpen()) {
                return;
            }
            if (event instanceof MouseEvent me && me.getID() == MouseEvent.MOUSE_PRESSED) {
                Component source = me.getComponent();
                if (source == null
                        || (!SwingUtilities.isDescendingFrom(source, card) && source != anchor)) {
                    hide();
                }
            } else if (event instanceof KeyEvent ke && ke.getID() == KeyEvent.KEY_PRESSED
                    && ke.getKeyCode() == KeyEvent.VK_ESCAPE) {
                hide();
            } else if (event instanceof ComponentEvent ce && ce.getID() == ComponentEvent.COMPONENT_RESIZED
                    && ce.getComponent() == ownerWindow) {
                hide();//只在主視窗大小改變時關閉（提示文字等其他視窗不影響）
            }
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(outsideListener,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.KEY_EVENT_MASK | AWTEvent.COMPONENT_EVENT_MASK);

        // 點到程式以外（其他程式、桌面、工作列）時，主視窗會失去焦點 → 關閉
        ownerWindow = SwingUtilities.getWindowAncestor(anchor);
        if (ownerWindow != null) {
            focusListener = new WindowAdapter() {
                @Override
                public void windowLostFocus(WindowEvent e) {
                    hide();
                }
            };
            ownerWindow.addWindowFocusListener(focusListener);
        }
    }

    // 開啟時以 GET /apitest 檢查伺服器
    private void checkServer(JComponent forCard, JLabel serverValue) {
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                try {
                    apiClient.checkBackend(APIclient.getApiTestEndpoint());
                    return true;
                } catch (APIclient.BackendUnavailableException e) {
                    return false;
                }
            }

            @Override
            protected void done() {
                if (card != forCard) {
                    return;//面板已關閉或重新開啟
                }
                boolean connected;
                try {
                    connected = get();
                } catch (Exception e) {
                    connected = false;
                }
                serverValue.setText(connected ? "Connected" : "Unavailable");
                serverValue.setForeground(connected ? Theme.PRIMARY : Theme.TEXT_MUTED);
            }
        }.execute();
    }

    // ==============================
    // 面板內容
    // ==============================

    private JComponent buildCard(JLabel serverValue) {
        JPanel panel = new Theme.CardPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(16, PADDING_X, 16, PADDING_X));

        String username = session == null || session.getUsername() == null ? "—" : session.getUsername();

        panel.add(Theme.label("Signed in as", Font.PLAIN, 12, Theme.TEXT_MUTED));
        JLabel name = Theme.label(username, Font.BOLD, 16, Theme.NAVY);
        name.setBorder(new EmptyBorder(2, 0, 0, 0));
        name.setToolTipText(username);//帳號很長時會以「…」截斷，滑過可看完整名稱
        Dimension namePref = name.getPreferredSize();
        name.setPreferredSize(new Dimension(Math.min(namePref.width, CONTENT_WIDTH), namePref.height));
        name.setMaximumSize(new Dimension(CONTENT_WIDTH, namePref.height));
        panel.add(name);

        panel.add(Box.createVerticalStrut(14));
        panel.add(Theme.divider(CONTENT_WIDTH));
        panel.add(Box.createVerticalStrut(12));

        panel.add(row("Signed in", valueLabel(
                formatTime(session == null ? null : session.getLoginAt()), Theme.TEXT)));
        panel.add(Box.createVerticalStrut(8));
        panel.add(row("Session expires", valueLabel(
                formatTime(session == null ? null : session.getExpiresAt()), Theme.TEXT)));
        panel.add(Box.createVerticalStrut(8));
        panel.add(row("Server", serverValue));

        panel.setPreferredSize(new Dimension(CARD_WIDTH, panel.getPreferredSize().height));
        // 吃掉面板內的滑鼠事件，避免點擊穿透到下層元件
        panel.addMouseListener(new MouseAdapter() { });
        return panel;
    }

    private static JComponent row(String key, JLabel value) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setPreferredSize(new Dimension(CONTENT_WIDTH, 20));
        row.setMaximumSize(new Dimension(CONTENT_WIDTH, 20));

        JLabel keyLabel = Theme.label(key, Font.PLAIN, 13, Theme.TEXT_MUTED);
        keyLabel.setPreferredSize(new Dimension(KEY_WIDTH, 20));
        keyLabel.setMinimumSize(new Dimension(KEY_WIDTH, 20));
        row.add(keyLabel);
        row.add(Box.createHorizontalGlue());
        row.add(value);
        return row;
    }

    private static JLabel valueLabel(String text, Color color) {
        JLabel label = Theme.label(text, Font.BOLD, 13, color);
        label.setHorizontalAlignment(SwingConstants.RIGHT);
        return label;
    }

    // 今天 → Today 14:30；明天 → Tomorrow 02:30；其他 → Dec 12, 14:30
    static String formatTime(Instant time) {
        if (time == null) {
            return "—";
        }
        ZonedDateTime local = time.atZone(ZoneId.systemDefault());
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        String clock = local.format(DateTimeFormatter.ofPattern("HH:mm"));
        if (local.toLocalDate().equals(today)) {
            return "Today " + clock;
        }
        if (local.toLocalDate().equals(today.plusDays(1))) {
            return "Tomorrow " + clock;
        }
        String pattern = local.getYear() == today.getYear() ? "MMM d, HH:mm" : "MMM d, yyyy HH:mm";
        return local.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH));
    }
}
