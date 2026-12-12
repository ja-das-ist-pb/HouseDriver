package frontend;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;


public final class Theme {

    private Theme() {
    }


    public static final Color NAVY = new Color(25, 54, 78);          // 主標題
    public static final Color PRIMARY = new Color(36, 84, 119);      // 主要操作、焦點、目前位置
    public static final Color PRIMARY_HOVER = new Color(29, 70, 100);
    public static final Color PRIMARY_PRESSED = new Color(22, 56, 81);
    public static final Color PRIMARY_DISABLED = new Color(150, 173, 191);

    public static final Color PAGE_BG = new Color(245, 248, 250);   // 頁面底色
    public static final Color SURFACE = Color.WHITE;                 // 卡片 / 工作區
    public static final Color BORDER = new Color(210, 220, 230);     // 元件邊框
    public static final Color DIVIDER = new Color(226, 232, 240);    // 區塊分隔線

    public static final Color TEXT = new Color(60, 70, 80);          // 一般文字、欄位標籤、導覽
    public static final Color TEXT_MUTED = new Color(110, 120, 132); // 說明文字

    public static final Color ACCENT_SOFT = new Color(203, 221, 255);       // NEW 按鈕（取自原圖）
    public static final Color ACCENT_SOFT_HOVER = new Color(188, 209, 250);
    public static final Color ACCENT_TEXT = new Color(49, 63, 90);          // NEW 文字（取自原圖）
    public static final Color SEARCH_BG = new Color(240, 248, 255);         // 搜尋框底色（取自原圖）
    public static final Color NAV_ACTIVE_BG = new Color(232, 239, 247);
    public static final Color NAV_HOVER_BG = new Color(241, 245, 249);

    // ===== 尺寸（以 4px 為基準的間距系統）=====
    public static final int RADIUS = 6;
    public static final int CARD_RADIUS = 8;
    public static final int CONTROL_HEIGHT = 40;

    // ===== 字體 =====
    private static final String FONT_FAMILY = pickFontFamily();

    private static String pickFontFamily() {
        String[] available = GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .getAvailableFontFamilyNames();
        for (String preferred : new String[]{"Segoe UI", "Helvetica Neue", "Arial"}) {
            for (String name : available) {
                if (name.equalsIgnoreCase(preferred)) {
                    return name;
                }
            }
        }
        return Font.SANS_SERIF;
    }

    /**
     * 直接 new Font("Segoe UI") 時，中文等字型裡沒有的字會變成方框。
     * 改從 StyleContext 取得：缺的字會自動改用系統的中文字型（Windows 繁中環境為細明體）顯示。
     * 再 deriveFont 一次，讓它不是 UIResource，避免外觀設定時被換回預設字型。
     */
    public static Font font(int style, int size) {
        return StyleContext.getDefaultStyleContext()
                .getFont(FONT_FAMILY, style, size)
                .deriveFont(style, (float) size);
    }

    // ==============================
    // 按鈕樣式
    // ==============================

    /** 主要操作（Login、Create Account）：實心深藍。 */
    public static void stylePrimary(AbstractButton button) {
        applyButtonUI(button, new FlatButtonUI(
                PRIMARY, PRIMARY_HOVER, PRIMARY_PRESSED, PRIMARY_DISABLED,
                Color.WHITE, null));
        button.setFont(font(Font.BOLD, 14));
    }

    /** 次要操作（Sign up、Search）：白底深藍框。 */
    public static void styleSecondary(AbstractButton button) {
        applyButtonUI(button, new FlatButtonUI(
                SURFACE, NAV_HOVER_BG, NAV_ACTIVE_BG, SURFACE,
                PRIMARY, BORDER));
        button.setFont(font(Font.BOLD, 14));
    }

    /** 建立類操作（NEW）：沿用原本淺藍色。 */
    public static void styleAccent(AbstractButton button) {
        applyButtonUI(button, new FlatButtonUI(
                ACCENT_SOFT, ACCENT_SOFT_HOVER, ACCENT_SOFT_HOVER, ACCENT_SOFT,
                ACCENT_TEXT, null));
        button.setFont(font(Font.BOLD, 14));
    }

    /** 低強調文字按鈕（Show / Hide、Sign out）：無底色，滑過才出現底色。 */
    public static void styleText(AbstractButton button, Color foreground) {
        applyButtonUI(button, new FlatButtonUI(
                null, NAV_HOVER_BG, NAV_ACTIVE_BG, null,
                foreground, null));
        button.setFont(font(Font.BOLD, 13));
    }

    /** 側邊導覽項目：左側色條 + 底色標示「目前所在位置」。 */
    public static void styleNav(AbstractButton button) {
        applyButtonUI(button, new NavButtonUI());
        button.setFont(font(Font.PLAIN, 14));
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setBorder(new EmptyBorder(0, 20, 0, 12));
    }

    public static void setNavActive(AbstractButton button, boolean active) {
        button.putClientProperty(NavButtonUI.ACTIVE_KEY, active);
        button.setFont(font(active ? Font.BOLD : Font.PLAIN, 14));
        button.repaint();
    }

    private static void applyButtonUI(AbstractButton button, BasicButtonUI ui) {
        button.setUI(ui);
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setBorder(new EmptyBorder(0, 16, 0, 16));
        // 停用時（例如登入請求進行中）不顯示手形游標
        button.setCursor(Cursor.getPredefinedCursor(
                button.isEnabled() ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        button.addPropertyChangeListener("enabled", e ->
                button.setCursor(Cursor.getPredefinedCursor(
                        button.isEnabled() ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR)));
    }

    /** 形狀用抗鋸齒；文字沿用系統桌面的字體平滑設定，與一般 JLabel 一致。 */
    private static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        applyDesktopTextHints(g2);
        return g2;
    }

    public static void applyDesktopTextHints(Graphics2D g2) {
        Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        if (hints instanceof java.util.Map<?, ?> map) {
            g2.addRenderingHints(map);
        } else {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
    }

    private static void drawButtonText(Graphics g, AbstractButton b, Rectangle textRect, String text, Color color) {
        Graphics2D g2 = smooth(g);
        g2.setColor(color);
        g2.setFont(b.getFont());
        g2.drawString(text, textRect.x, textRect.y + g2.getFontMetrics().getAscent());
        g2.dispose();
    }

    /** 扁平按鈕：狀態（一般 / 滑過 / 按下 / 停用 / 鍵盤焦點）以顏色區分。 */
    private static class FlatButtonUI extends BasicButtonUI {
        private final Color bg, hover, pressed, disabled, fg, border;

        FlatButtonUI(Color bg, Color hover, Color pressed, Color disabled, Color fg, Color border) {
            this.bg = bg;
            this.hover = hover;
            this.pressed = pressed;
            this.disabled = disabled;
            this.fg = fg;
            this.border = border;
        }

        @Override
        public void paint(Graphics g, JComponent c) {
            AbstractButton b = (AbstractButton) c;
            ButtonModel m = b.getModel();
            Color fill;
            if (!m.isEnabled()) {
                fill = disabled;
            } else if (m.isPressed() && m.isArmed()) {
                fill = pressed;
            } else if (m.isRollover()) {
                fill = hover;
            } else {
                fill = bg;
            }

            Graphics2D g2 = smooth(g);
            int w = c.getWidth(), h = c.getHeight();
            if (fill != null) {
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, w, h, RADIUS * 2, RADIUS * 2);
            }
            if (border != null) {
                g2.setColor(b.isFocusOwner() ? PRIMARY : border);
                g2.drawRoundRect(0, 0, w - 1, h - 1, RADIUS * 2, RADIUS * 2);
            } else if (b.isFocusOwner() && fill != null) {
                // 鍵盤焦點：內縮一圈白線，讓 Tab 移動位置可辨識
                g2.setColor(new Color(255, 255, 255, 170));
                g2.drawRoundRect(2, 2, w - 5, h - 5, RADIUS * 2 - 4, RADIUS * 2 - 4);
            } else if (b.isFocusOwner()) {
                // 無底色的文字按鈕（Show / Hide）：焦點時顯示深藍外框
                g2.setColor(PRIMARY);
                g2.drawRoundRect(1, 1, w - 3, h - 3, RADIUS * 2 - 2, RADIUS * 2 - 2);
            }
            g2.dispose();

            super.paint(g, c);
        }

        @Override
        protected void paintText(Graphics g, AbstractButton b, Rectangle textRect, String text) {
            ButtonModel m = b.getModel();
            // 停用時：白底 / 無底色按鈕用灰字，深色按鈕用白字（避免白底白字看不見）
            Color color = m.isEnabled() ? fg : (bg == null || SURFACE.equals(bg) ? TEXT_MUTED : Color.WHITE);
            drawButtonText(g, b, textRect, text, color);
        }
    }

    /** 側邊導覽：選中時左側 3px 主色條 + 淺藍底，文字轉為主色。 */
    private static class NavButtonUI extends BasicButtonUI {
        static final String ACTIVE_KEY = "homedrive.nav.active";

        @Override
        public void paint(Graphics g, JComponent c) {
            AbstractButton b = (AbstractButton) c;
            boolean active = Boolean.TRUE.equals(b.getClientProperty(ACTIVE_KEY));
            Graphics2D g2 = smooth(g);
            int w = c.getWidth(), h = c.getHeight();
            if (active) {
                g2.setColor(NAV_ACTIVE_BG);
                g2.fillRoundRect(0, 0, w, h, RADIUS * 2, RADIUS * 2);
                g2.setColor(PRIMARY);
                g2.fillRect(0, 8, 3, h - 16);
            } else if (b.getModel().isRollover()) {
                g2.setColor(NAV_HOVER_BG);
                g2.fillRoundRect(0, 0, w, h, RADIUS * 2, RADIUS * 2);
            }
            if (b.isFocusOwner() && !active) {
                g2.setColor(BORDER);
                g2.drawRoundRect(0, 0, w - 1, h - 1, RADIUS * 2, RADIUS * 2);
            }
            g2.dispose();
            super.paint(g, c);
        }

        @Override
        protected void paintText(Graphics g, AbstractButton b, Rectangle textRect, String text) {
            boolean active = Boolean.TRUE.equals(b.getClientProperty(ACTIVE_KEY));
            drawButtonText(g, b, textRect, text, active ? PRIMARY : TEXT);
        }
    }

    // ==============================
    // 輸入框樣式
    // ==============================

    /** 單一輸入框（放在白色卡片上）：取得焦點時邊框轉為主色，標示目前輸入位置。 */
    public static void styleField(JTextField field) {
        field.setFont(font(Font.PLAIN, 14));
        field.setForeground(TEXT);
        field.setOpaque(false);
        field.setCaretColor(PRIMARY);
        field.setSelectionColor(ACCENT_SOFT);
        RoundedBorder border = new RoundedBorder(null);
        field.setBorder(border);
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                border.focused = true;
                field.repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                border.focused = false;
                field.repaint();
            }
        });
    }

    /**
     * 輸入框 + 右側動作按鈕（例如密碼的 Show / Hide），合併為同一個外框。
     * container 的版面配置與子元件維持原程式設定，這裡只改外觀。
     */
    public static void styleInputGroup(JPanel container, JTextField field, AbstractButton action) {
        styleInputGroup(container, field, action, SURFACE);
    }

    /** 同上，可指定欄位底色（例如搜尋框沿用原本的淺藍底）；action 可為 null。 */
    public static void styleInputGroup(JPanel container, JTextField field, AbstractButton action, Color fill) {
        field.setFont(font(Font.PLAIN, 14));
        field.setForeground(TEXT);
        field.setOpaque(false);
        field.setCaretColor(PRIMARY);
        field.setSelectionColor(ACCENT_SOFT);
        field.setBorder(new EmptyBorder(0, 0, 0, 4));

        if (action != null) {
            styleText(action, PRIMARY);
            action.setBorder(new EmptyBorder(0, 10, 0, 10));
            // 固定寬度：切換 Show / Hide 時輸入框寬度不會跳動
            action.setPreferredSize(new Dimension(64, CONTROL_HEIGHT - 4));
        }

        RoundedBorder border = new RoundedBorder(fill);
        container.setOpaque(false);
        container.setBorder(border);
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                border.focused = true;
                container.repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                border.focused = false;
                container.repaint();
            }
        });
    }

    /**
     * 圓角外框。fill 不為 null 時（只用在容器上）會先畫底色：
     * Swing 的繪製順序是 元件本身 → 邊框 → 子元件，所以子元件（輸入框文字）仍在底色之上。
     */
    static class RoundedBorder extends AbstractBorder {
        private final Color fill;
        boolean focused;

        RoundedBorder(Color fill) {
            this.fill = fill;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = smooth(g);
            if (fill != null) {
                g2.setColor(fill);
                g2.fillRoundRect(x, y, w, h, RADIUS * 2, RADIUS * 2);
            }
            g2.setColor(focused ? PRIMARY : BORDER);
            g2.drawRoundRect(x, y, w - 1, h - 1, RADIUS * 2, RADIUS * 2);
            if (focused) {
                g2.drawRoundRect(x + 1, y + 1, w - 3, h - 3, RADIUS * 2 - 2, RADIUS * 2 - 2);
            }
            g2.dispose();
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return new Insets(2, 12, 2, 12);
        }

        @Override
        public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(2, 12, 2, 12);
            return insets;
        }
    }

    // ==============================
    // 版面元件
    // ==============================

    /** 白色卡片：1px 邊框界定範圍，不使用陰影或漸層。 */
    public static class CardPanel extends JPanel {
        public CardPanel() {
            setOpaque(false);
            setBackground(SURFACE);
        }

        public CardPanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
            setBackground(SURFACE);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(getBackground());
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), CARD_RADIUS * 2, CARD_RADIUS * 2);
            g2.setColor(BORDER);
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, CARD_RADIUS * 2, CARD_RADIUS * 2);
            g2.dispose();
        }
    }

    /** 1px 水平分隔線。 */
    public static JComponent divider(int width) {
        JPanel line = new JPanel();
        line.setBackground(DIVIDER);
        line.setOpaque(true);
        Dimension size = new Dimension(width, 1);
        line.setPreferredSize(size);
        line.setMaximumSize(new Dimension(width, 1));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        return line;
    }

    public static JLabel label(String text, int style, int size, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font(style, size));
        label.setForeground(color);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }
}
