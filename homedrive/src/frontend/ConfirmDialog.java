package frontend;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/**
 * 與 Move 視窗同樣式的確認視窗（取代系統預設的 JOptionPane 按鈕樣式）。
 * 用在會覆蓋或永久刪除資料的操作：一開始焦點在 Cancel，按 Enter 或 Esc 都不會誤執行。
 * 標題與說明都會自動換行，長檔名（含中文）也能完整看到要處理的是哪一個。
 */
public final class ConfirmDialog {

    static final int TEXT_WIDTH = 408; // 內容寬度：視窗 440 扣掉左右留白

    private ConfirmDialog() {
    }

    /** 使用者按下 actionText 按鈕才回傳 true；取消、Esc、關閉視窗都回傳 false */
    public static boolean show(Component parent, String title, String heading, String detail, String actionText) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(Theme.SURFACE);
        content.setBorder(new EmptyBorder(16, 16, 16, 16));
        dialog.setContentPane(content);

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setOpaque(false);
        text.add(wrapped(heading, Theme.font(Font.BOLD, 15), Theme.NAVY));
        if (detail != null && !detail.isEmpty()) {
            text.add(Box.createVerticalStrut(8));
            text.add(wrapped(detail, Theme.font(Font.PLAIN, 13), Theme.TEXT));
        }
        content.add(text, BorderLayout.CENTER);

        boolean[] confirmed = {false};
        JButton cancel = new JButton("Cancel");
        Theme.styleSecondary(cancel);
        size(cancel, 96);
        JButton action = new JButton(actionText);
        Theme.stylePrimary(action);
        size(action, Math.max(120, action.getFontMetrics(action.getFont()).stringWidth(actionText) + 40));
        cancel.addActionListener(e -> dialog.dispose());
        action.addActionListener(e -> {
            confirmed[0] = true;
            dialog.dispose();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(action);
        content.add(buttons, BorderLayout.SOUTH);

        dialog.getRootPane().setDefaultButton(cancel);
        enterClicksFocused(cancel, action);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(cancel::requestFocusInWindow);
        dialog.setVisible(true);
        return confirmed[0];
    }

    /** 固定寬度、自動換行的文字（高度依內容計算，不會被截掉） */
    static JTextArea wrapped(String value, Font font, Color color) {
        JTextArea area = new JTextArea(value);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(font);
        area.setForeground(color);
        area.setBorder(null);
        area.setAlignmentX(Component.LEFT_ALIGNMENT);
        area.setSize(new Dimension(TEXT_WIDTH, Short.MAX_VALUE)); // 先給寬度，preferred 高度才會依換行計算
        Dimension preferred = new Dimension(TEXT_WIDTH, area.getPreferredSize().height);
        area.setPreferredSize(preferred);
        area.setMaximumSize(preferred);
        return area;
    }

    /**
     * Enter 按「目前有焦點的按鈕」：用 Tab 移到 Cancel 再按 Enter 就是取消，
     * 不會因為預設按鈕而執行另一個動作。
     */
    static void enterClicksFocused(JButton... buttons) {
        for (JButton b : buttons) {
            b.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "clickFocused");
            b.getActionMap().put("clickFocused", new AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    b.doClick();
                }
            });
        }
    }

    static void size(JComponent c, int width) {
        Dimension d = new Dimension(width, 36);
        c.setPreferredSize(d);
        c.setMinimumSize(d);
        c.setMaximumSize(d);
    }
}
