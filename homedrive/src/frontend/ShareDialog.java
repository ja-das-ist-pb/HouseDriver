package frontend;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;

/**
 * 分享設定視窗（與 Move / 確認視窗同樣式）：輸入對方帳號，選擇存取方式。
 * - Can view / Can edit：新增分享，或修改同一個人的權限（再設定一次即覆蓋）
 * - Remove access（後端 inherit）：刪除「這個項目」給對方的分享；若上層資料夾也有分享給他，他仍看得到
 * - Block access（後端 none）：即使上層資料夾有分享，對方也看不到這個項目；再分享一次即可解除
 * 後端沒有「列出分享對象」的 API，所以這裡無法顯示目前分享給了誰。
 */
public final class ShareDialog {

    /** username + 後端的 permission 值（read / edit / inherit / none） */
    public record Result(String username, String permission) {
    }

    private static final String USERNAME_PATTERN = "[A-Za-z0-9][A-Za-z0-9_-]{0,63}";

    private ShareDialog() {
    }

    /** 取消回傳 null */
    public static Result show(Component parent, String itemName) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "Share", Dialog.ModalityType.APPLICATION_MODAL);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(Theme.SURFACE);
        content.setBorder(new EmptyBorder(16, 16, 16, 16));
        dialog.setContentPane(content);

        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setOpaque(false);

        // 視窗內就寫出要分享的項目（標題列可能被截斷）
        form.add(ConfirmDialog.wrapped("Share \"" + itemName + "\"", Theme.font(Font.BOLD, 15), Theme.NAVY));
        form.add(Box.createVerticalStrut(14));

        form.add(label("Username", Font.BOLD, 13, Theme.NAVY));
        form.add(Box.createVerticalStrut(6));
        JTextField username = new JTextField();
        Theme.styleField(username);
        username.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension fieldSize = new Dimension(ConfirmDialog.TEXT_WIDTH, Theme.CONTROL_HEIGHT);
        username.setPreferredSize(fieldSize);
        username.setMaximumSize(fieldSize);
        form.add(username);
        form.add(Box.createVerticalStrut(4));
        form.add(label("Exact username (case-sensitive): letters, numbers, _ or -, no spaces.",
                Font.PLAIN, 12, Theme.TEXT_MUTED));
        form.add(Box.createVerticalStrut(14));

        form.add(label("Access", Font.BOLD, 13, Theme.NAVY));
        ButtonGroup group = new ButtonGroup();
        JRadioButton view = option("Can view", "Can open and download.", group, form);
        JRadioButton edit = option("Can edit", "Can also rename, add folders and files, and upload new versions.", group, form);
        JRadioButton remove = option("Remove access",
                "Stops sharing this item with this person. If a folder above it is shared with them, they still see it through that folder.",
                group, form);
        JRadioButton block = option("Block access",
                "Hides this item from this person even if a folder above it is shared with them. Share it with them again to undo.",
                group, form);
        view.setSelected(true);
        form.add(Box.createVerticalStrut(8));
        form.add(label("Sharing again with the same person changes their access.", Font.PLAIN, 12, Theme.TEXT_MUTED));
        content.add(form, BorderLayout.CENTER);

        Result[] result = {null};
        JButton cancel = new JButton("Cancel");
        Theme.styleSecondary(cancel);
        ConfirmDialog.size(cancel, 96);
        JButton action = new JButton("Share");
        Theme.stylePrimary(action);
        ConfirmDialog.size(action, 150);

        Runnable update = () -> {
            action.setText(remove.isSelected() ? "Remove access" : block.isSelected() ? "Block access" : "Share");
            action.setEnabled(username.getText().strip().matches(USERNAME_PATTERN));
        };
        username.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { update.run(); }
            @Override public void removeUpdate(DocumentEvent e) { update.run(); }
            @Override public void changedUpdate(DocumentEvent e) { update.run(); }
        });
        for (JRadioButton b : new JRadioButton[]{view, edit, remove, block}) b.addActionListener(e -> update.run());
        update.run();

        cancel.addActionListener(e -> dialog.dispose());
        action.addActionListener(e -> {
            String permission = remove.isSelected() ? "inherit"
                    : block.isSelected() ? "none"
                    : edit.isSelected() ? "edit" : "read";
            result[0] = new Result(username.getText().strip(), permission);
            dialog.dispose();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(action);
        content.add(buttons, BorderLayout.SOUTH);

        // 在輸入框按 Enter = 主要按鈕；焦點在某個按鈕時，Enter 按的是那個按鈕（Cancel 就是取消）
        dialog.getRootPane().setDefaultButton(action);
        ConfirmDialog.enterClicksFocused(cancel, action);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(username::requestFocusInWindow);
        dialog.setVisible(true);
        return result[0];
    }

    private static JComponent label(String text, int style, int size, Color color) {
        return ConfirmDialog.wrapped(text, Theme.font(style, size), color);
    }

    /** 選項本身粗體、下面灰字說明（自動換行），讓人一眼看出差別 */
    private static JRadioButton option(String text, String hint, ButtonGroup group, JPanel form) {
        JRadioButton b = new JRadioButton(text);
        b.setFont(Theme.font(Font.BOLD, 14));
        b.setForeground(Theme.TEXT);
        b.setOpaque(false);
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        group.add(b);
        form.add(Box.createVerticalStrut(6));
        form.add(b);
        JPanel hintRow = new JPanel(new BorderLayout());
        hintRow.setOpaque(false);
        hintRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        hintRow.setBorder(new EmptyBorder(0, 24, 0, 0));
        JTextArea h = ConfirmDialog.wrapped(hint, Theme.font(Font.PLAIN, 12), Theme.TEXT_MUTED);
        // 縮排後寬度變小，重新計算換行高度
        h.setSize(new Dimension(ConfirmDialog.TEXT_WIDTH - 24, Short.MAX_VALUE));
        Dimension d = new Dimension(ConfirmDialog.TEXT_WIDTH - 24, h.getUI().getPreferredSize(h).height);
        h.setPreferredSize(d);
        h.setMaximumSize(d);
        hintRow.add(h, BorderLayout.CENTER);
        hintRow.setMaximumSize(new Dimension(ConfirmDialog.TEXT_WIDTH, d.height));
        form.add(hintRow);
        return b;
    }
}
