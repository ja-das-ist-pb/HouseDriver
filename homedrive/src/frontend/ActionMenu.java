package frontend;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.HashMap;
import java.util.Map;

/**
 * 依設計稿（互動按鍵資料夾）繪製的選單：右鍵檔案選單、NEW 選單、排序選單共用。
 * 每列 = 圖示 + 文字；滑過或用方向鍵選到時整列變灰（設計稿的「點擊框」）。
 * 仍是 JPopupMenu，所以鍵盤操作（上下鍵、Enter、Esc）與原本的系統選單相同。
 */
public class ActionMenu extends JPopupMenu {

    /** 右鍵選單底色（取自「按資料夾或文件右鍵出現的清單」） */
    public static final Color CONTEXT_BG = new Color(0xEB, 0xF4, 0xF7);
    /** NEW 選單底色（取自「新增選單」） */
    public static final Color NEW_BG = new Color(0xF0, 0xF8, 0xFF);
    /** 滑過 / 選到時的底色（取自「點擊框」） */
    private static final Color HOVER_BG = new Color(0xD7, 0xD7, 0xD7);

    private static final int ROW_HEIGHT = 40;
    private static final int ICON_SIZE = 24;
    private static final int ICON_X = 14;
    private static final int TEXT_X = ICON_X + ICON_SIZE + 14;
    private static final int MIN_WIDTH = 208;

    private static final Map<String, Image> IMAGE_CACHE = new HashMap<>();

    public ActionMenu(Color background) {
        setBackground(background);
        setOpaque(true);
        setBorder(new CompoundBorder(new LineBorder(Theme.BORDER, 1), new EmptyBorder(4, 0, 4, 0)));
    }

    /** 一般項目：iconName 對應 images/menu/ 底下的檔名（不含 .png）。 */
    public JMenuItem addAction(String iconName, String text, Runnable action) {
        Item item = new Item(icon(iconName, ICON_SIZE), text, false, false);
        item.addActionListener(e -> action.run());
        add(item);
        return item;
    }

    /** 單選項目（排序方式）：目前選取的項目左側打勾、文字加粗。 */
    public JMenuItem addChoice(String text, boolean selected, Runnable action) {
        Item item = new Item(null, text, true, selected);
        item.addActionListener(e -> action.run());
        add(item);
        return item;
    }

    /** 分隔線：把會造成資料變動的項目（Delete）與其他項目分開，降低誤按。 */
    public void addDivider() {
        add(new Separator() {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(1, 9);
            }

            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Theme.DIVIDER);
                g.fillRect(12, getHeight() / 2, getWidth() - 24, 1);
            }
        });
    }

    // ==============================
    // 圖示載入（56px 原圖，以 1/2 顯示，高解析度螢幕也清楚）
    // ==============================

    public static Icon icon(String name, int size) {
        if (name == null) {
            return null;
        }
        Image image = IMAGE_CACHE.computeIfAbsent(name, key -> {
            java.net.URL url = ActionMenu.class.getResource("/images/menu/" + key + ".png");
            return url == null ? null : new ImageIcon(url).getImage();
        });
        if (image == null) {
            return null;
        }
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2.drawImage(image, x, y, size, size, null);
                g2.dispose();
            }

            @Override
            public int getIconWidth() {
                return size;
            }

            @Override
            public int getIconHeight() {
                return size;
            }
        };
    }

    // ==============================
    // 選單項目
    // ==============================

    private static class Item extends JMenuItem {
        private final Icon itemIcon;
        private final boolean choice;
        private final boolean chosen;

        Item(Icon icon, String text, boolean choice, boolean chosen) {
            super(text);
            this.itemIcon = icon;
            this.choice = choice;
            this.chosen = chosen;
            setOpaque(false);
            setBorder(new EmptyBorder(0, 0, 0, 0));
            setFont(Theme.font(chosen ? Font.BOLD : Font.PLAIN, 14));
            setForeground(Theme.ACCENT_TEXT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            int width = TEXT_X + fm.stringWidth(getText()) + 28;
            return new Dimension(Math.max(MIN_WIDTH, width), ROW_HEIGHT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Theme.applyDesktopTextHints(g2);

            if (isEnabled() && getModel().isArmed()) {
                g2.setColor(HOVER_BG);
                g2.fillRect(0, 0, getWidth(), getHeight());
            }

            int iconY = (getHeight() - ICON_SIZE) / 2;
            if (itemIcon != null) {
                itemIcon.paintIcon(this, g2, ICON_X, iconY);
            } else if (choice && chosen) {
                // 打勾：表示目前的排序方式
                g2.setColor(Theme.ACCENT_TEXT);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D check = new Path2D.Double();
                int cx = ICON_X + 5, cy = getHeight() / 2;
                check.moveTo(cx, cy);
                check.lineTo(cx + 4, cy + 4);
                check.lineTo(cx + 12, cy - 5);
                g2.draw(check);
            }

            g2.setFont(getFont());
            g2.setColor(isEnabled() ? getForeground() : Theme.TEXT_MUTED);
            FontMetrics fm = g2.getFontMetrics();
            int baseline = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(getText(), TEXT_X, baseline);
            g2.dispose();
        }
    }
}
