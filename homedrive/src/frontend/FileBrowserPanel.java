package frontend;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * 檔案瀏覽面板（My Cloud / Garbage 共用）。
 * 功能：顯示資料夾內容、雙擊進入資料夾、右鍵選單（重新命名 / 移動 / 刪除 / 新增資料夾）、搜尋。
 * 所有網路請求都在背景執行緒做，完成後才更新畫面。
 *
 * rootPath：後端的根資料夾名稱，"mycloud" 或 "garbage"
 * readOnly：true 時只能瀏覽，不能修改（後端的 garbage 本來就是唯讀）
 */
public class FileBrowserPanel extends JPanel {

    /** 表格中的一列：項目本身 + 它的完整路徑（刪除 API 需要路徑） */
    private static class Row {
        final FilesApi.FileEntry entry;
        final String path;

        Row(FilesApi.FileEntry entry, String path) {
            this.entry = entry;
            this.path = path;
        }
    }

    private final String rootPath;
    private final boolean readOnly;
    private final TransferController transfer;
    private final JLabel transferStatus = new JLabel(" ");
    private final FilesApi api; // 沒有登入資訊（單獨預覽畫面）時為 null

    private String currentPath;
    private boolean searchMode = false;
    private String lastQuery = "";
    // 從搜尋結果點進資料夾時，記住當時的關鍵字，讓使用者可以回到搜尋結果
    private String searchOrigin = null;
    private final List<Row> rows = new ArrayList<>();

    private final DefaultTableModel tableModel = new DefaultTableModel(new Object[]{"Name", "Type", "Size"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(tableModel);
    private final JButton upButton = new JButton("Up");
    private final JLabel pathLabel = new JLabel();
    private final JButton backButton = new JButton("Back to results");

    public FileBrowserPanel(String rootPath, boolean readOnly, UserSession session) {
        this(rootPath, readOnly, session, () -> {});
    }

    public FileBrowserPanel(String rootPath, boolean readOnly, UserSession session, Runnable onUnauthorized) {
        this.rootPath = rootPath;
        this.readOnly = readOnly;
        this.api = session == null ? null : new FilesApi(session);
        this.currentPath = rootPath;
        this.transfer = session == null ? null : new TransferController(
                new TransferApi(APIclient.BASE_URL), this,
                () -> isShowing() || SwingUtilities.getWindowAncestor(this) != null ? session.getAccessToken() : null,
                transferStatus::setText, this::reloadView, onUnauthorized);

        setOpaque(false);
        setLayout(new BorderLayout(0, 8));
        add(buildTopBar(), BorderLayout.NORTH);
        add(buildTable(), BorderLayout.CENTER);
        add(transferStatus, BorderLayout.SOUTH);

        updateHeader();
        refresh();
    }

    // ================= 對外的方法（給 HomePanel 呼叫） =================

    /** 回到最上層資料夾並重新載入（側邊欄點 My Cloud / Garbage Content 時呼叫，同時離開搜尋模式） */
    public void refresh() {
        load(rootPath, null);
    }

    /** 搜尋；關鍵字是空的就回到資料夾檢視 */
    public void search(String query) {
        if (api == null) return;
        final String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            load(currentPath);
            return;
        }
        async(() -> api.search(q), hits -> {
            searchMode = true;
            searchOrigin = null;
            lastQuery = q;
            rows.clear();
            for (FilesApi.SearchHit hit : hits) {
                rows.add(new Row(hit.item, hit.path));
            }
            rows.sort((a, b) -> a.path.compareToIgnoreCase(b.path));
            fillTable();
            updateHeader();
        });
    }

    /** 跳出輸入視窗，在目前的資料夾新增資料夾（HomePanel 的 New 按鈕會呼叫） */
    public void promptNewFolder() {
        if (readOnly || api == null) return;
        String input = JOptionPane.showInputDialog(this, "Folder name:", "New folder", JOptionPane.PLAIN_MESSAGE);
        if (input == null) return;
        final String name = input.trim();
        if (name.isEmpty()) return;
        final String parent = currentPath;
        async(() -> {
            api.createFolder(parent, name);
            return Boolean.TRUE;
        }, ok -> load(parent));
    }

    public void promptUpload() {
        if (transfer == null || readOnly || searchMode || !"mycloud".equals(rootPath)) return;
        transfer.upload(currentPath, null);
    }

    // ================= 畫面建立 =================

    private JComponent buildTopBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setOpaque(false);
        upButton.addActionListener(e -> onUp());
        bar.add(upButton, BorderLayout.WEST);
        pathLabel.setFont(pathLabel.getFont().deriveFont(Font.BOLD, 14f));
        bar.add(pathLabel, BorderLayout.CENTER);
        backButton.setVisible(false);
        backButton.addActionListener(e -> {
            String query = searchOrigin;
            if (query != null) {
                search(query);
            }
        });
        bar.add(backButton, BorderLayout.EAST);
        return bar;
    }

    private JComponent buildTable() {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(28);
        table.setShowGrid(false);
        table.setFillsViewportHeight(true); // 空白處也能點到表格（右鍵「新增資料夾」要用）
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                showMenuIfPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showMenuIfPopup(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0 && row < rows.size()) {
                        Row selected = rows.get(row);
                        if (selected.entry.isFolder()) {
                            load(selected.path, searchMode ? lastQuery : searchOrigin);
                        } else if (transfer != null && !"garbage".equals(rootPath)) {
                            // NEW: Double-click to open a file.
                            transfer.openFile(selected.entry.id, selected.entry.name);
                        }
                    }
                }
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(0xD0D5DD)));
        return scroll;
    }

    private void updateHeader() {
        backButton.setVisible(!searchMode && searchOrigin != null);
        if (searchMode) {
            upButton.setText("Back");
            upButton.setEnabled(true);
            pathLabel.setText("Search results for \"" + lastQuery + "\"");
        } else {
            upButton.setText("Up");
            upButton.setEnabled(!currentPath.equals(rootPath));
            pathLabel.setText(pretty(currentPath));
        }
    }

    private void onUp() {
        if (searchMode) {
            load(currentPath);
            return;
        }
        int slash = currentPath.lastIndexOf('/');
        if (slash > 0) {
            load(currentPath.substring(0, slash));
        }
    }

    // ================= 右鍵選單 =================

    private void showMenuIfPopup(MouseEvent e) {
        if (!e.isPopupTrigger() || api == null) return;
        int index = table.rowAtPoint(e.getPoint());
        JPopupMenu menu = new JPopupMenu();

        if (index >= 0 && index < rows.size()) {
            table.setRowSelectionInterval(index, index);
            final Row row = rows.get(index);
            if (!row.entry.isFolder() && transfer != null) {
                // NEW: Open from the context menu.
                if (!"garbage".equals(rootPath)) {
                    JMenuItem open = new JMenuItem("Open");
                    open.addActionListener(ev -> transfer.openFile(row.entry.id, row.entry.name));
                    menu.add(open);
                }
                JMenuItem download = new JMenuItem("Download");
                download.addActionListener(ev -> transfer.download(row.entry.id, row.entry.name));
                menu.add(download);
            }
            if (!readOnly && row.path.startsWith("mycloud/") && "owner".equals(row.entry.permission) && transfer != null) {
                JMenuItem share = new JMenuItem("Share...");
                share.addActionListener(ev -> transfer.share(row.path, row.entry.permission));
                menu.add(share);
            }
            if (!readOnly) {
            JMenuItem rename = new JMenuItem("Rename");
            rename.addActionListener(ev -> promptRename(row));
            JMenuItem move = new JMenuItem("Move to...");
            move.addActionListener(ev -> promptMove(row));
            JMenuItem delete = new JMenuItem("Delete");
            delete.addActionListener(ev -> promptDelete(row));
            menu.add(rename);
            menu.add(move);
            menu.addSeparator();
            menu.add(delete);
            }
        } else {
            table.clearSelection();
            if (searchMode || readOnly) return;
            JMenuItem newFolder = new JMenuItem("New folder");
            newFolder.addActionListener(ev -> promptNewFolder());
            menu.add(newFolder);
            JMenuItem upload = new JMenuItem("Upload file");
            upload.addActionListener(ev -> promptUpload());
            menu.add(upload);
        }
        if (menu.getComponentCount() == 0) return;
        menu.show(e.getComponent(), e.getX(), e.getY());
    }

    private void promptRename(Row row) {
        Object input = JOptionPane.showInputDialog(this, "New name:", "Rename",
                JOptionPane.PLAIN_MESSAGE, null, null, row.entry.name);
        if (input == null) return;
        final String newName = input.toString().trim();
        if (newName.isEmpty() || newName.equals(row.entry.name)) return;
        final String id = row.entry.id;
        async(() -> {
            api.rename(id, newName);
            return Boolean.TRUE;
        }, ok -> reloadView());
    }

    private void promptDelete(Row row) {
        String message = "Move \"" + row.entry.name + "\" to Garbage?"
                + (row.entry.isFolder() ? "\nEverything inside it will be moved too." : "");
        int choice = JOptionPane.showConfirmDialog(this, message, "Delete",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) return;
        final String path = row.path;
        async(() -> {
            api.delete(path);
            return Boolean.TRUE;
        }, ok -> reloadView());
    }

    private void promptMove(Row row) {
        final String destination = pickDestination(row);
        if (destination == null) return;
        final String id = row.entry.id;
        async(() -> {
            api.move(id, destination);
            return Boolean.TRUE;
        }, ok -> reloadView());
    }

    /**
     * 跳出「選擇目的資料夾」視窗：雙擊進入資料夾、Up 回上一層、Move here 確定。
     * 只能選 mycloud 底下的資料夾（後端的規定）。取消則回傳 null。
     * 這裡的請求量很小，直接在視窗內同步呼叫。
     */
    private String pickDestination(Row moving) {
        final String[] chosen = {null};
        final String[] folder = {"mycloud"};

        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = new JDialog(owner, "Move \"" + moving.entry.name + "\" to...",
                Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setLayout(new BorderLayout(8, 8));

        JLabel where = new JLabel();
        DefaultListModel<FilesApi.FileEntry> model = new DefaultListModel<>();
        JList<FilesApi.FileEntry> list = new JList<>(model);
        JButton up = new JButton("Up");
        JButton moveHere = new JButton("Move here");
        JButton cancel = new JButton("Cancel");

        Runnable reload = () -> {
            try {
                model.clear();
                for (FilesApi.FileEntry e : api.list(folder[0])) {
                    if (e.isFolder() && !e.id.equals(moving.entry.id)) {
                        model.addElement(e);
                    }
                }
                where.setText(pretty(folder[0]));
                up.setEnabled(!"mycloud".equals(folder[0]));
            } catch (Exception ex) {
                showError(ex);
            }
        };

        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    FilesApi.FileEntry selected = list.getSelectedValue();
                    if (selected != null) {
                        folder[0] = folder[0] + "/" + selected.name;
                        reload.run();
                    }
                }
            }
        });
        up.addActionListener(e -> {
            int slash = folder[0].lastIndexOf('/');
            if (slash > 0) {
                folder[0] = folder[0].substring(0, slash);
                reload.run();
            }
        });
        moveHere.addActionListener(e -> {
            chosen[0] = folder[0];
            dialog.dispose();
        });
        cancel.addActionListener(e -> dialog.dispose());

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
        top.add(up, BorderLayout.WEST);
        top.add(where, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(cancel);
        buttons.add(moveHere);

        dialog.add(top, BorderLayout.NORTH);
        dialog.add(new JScrollPane(list), BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.setSize(380, 420);
        dialog.setLocationRelativeTo(this);

        reload.run();
        dialog.setVisible(true); // 會等到視窗關閉才繼續
        return chosen[0];
    }

    // ================= 載入與顯示 =================

    private void load(String path) {
        load(path, searchOrigin); // 在資料夾裡操作時，維持原本的「回到搜尋結果」
    }

    private void load(String path, String origin) {
        if (api == null) return;
        async(() -> api.list(path), items -> {
            currentPath = path;
            searchMode = false;
            searchOrigin = origin;
            rows.clear();
            for (FilesApi.FileEntry e : items) {
                rows.add(new Row(e, path + "/" + e.name));
            }
            // 資料夾排前面，同類依名稱排序
            rows.sort((a, b) -> {
                if (a.entry.isFolder() != b.entry.isFolder()) {
                    return a.entry.isFolder() ? -1 : 1;
                }
                return a.entry.name.compareToIgnoreCase(b.entry.name);
            });
            fillTable();
            updateHeader();
        });
    }

    private void reloadView() {
        if (searchMode) {
            search(lastQuery);
        } else {
            load(currentPath);
        }
    }

    private void fillTable() {
        tableModel.setColumnIdentifiers(searchMode
                ? new Object[]{"Name", "Type", "Size", "Location"}
                : new Object[]{"Name", "Type", "Size"});
        tableModel.setRowCount(0);
        for (Row row : rows) {
            FilesApi.FileEntry e = row.entry;
            String type = e.isFolder() ? "Folder" : "File";
            String size = e.isFolder() ? "-" : formatSize(e.size);
            if (searchMode) {
                int slash = row.path.lastIndexOf('/');
                String location = slash > 0 ? row.path.substring(0, slash) : row.path;
                tableModel.addRow(new Object[]{e.name, type, size, pretty(location)});
            } else {
                tableModel.addRow(new Object[]{e.name, type, size});
            }
        }
    }

    // ================= 小工具 =================

    /** 在背景執行緒做 work，完成後在 UI 執行緒呼叫 onSuccess；失敗就跳錯誤視窗 */
    private <T> void async(Callable<T> work, Consumer<T> onSuccess) {
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                try {
                    onSuccess.accept(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    showError(e.getCause());
                }
            }
        }.execute();
    }

    private void showError(Throwable error) {
        String message;
        if (error instanceof FilesApi.ApiException) {
            message = error.getMessage();
        } else if (error instanceof IOException) {
            message = "Cannot reach the server. Is the backend running?";
        } else {
            message = "Something went wrong: " + error.getMessage();
        }
        JOptionPane.showMessageDialog(this, message, "HomeDrive", JOptionPane.WARNING_MESSAGE);
    }

    /** mycloud/Photos → My Cloud / Photos */
    private static String pretty(String path) {
        String root = path;
        String rest = "";
        int slash = path.indexOf('/');
        if (slash >= 0) {
            root = path.substring(0, slash);
            rest = path.substring(slash);
        }
        String title;
        switch (root) {
            case "mycloud":
                title = "My Cloud";
                break;
            case "garbage":
                title = "Garbage Content";
                break;
            case "sharewithme":
                title = "Shared with me";
                break;
            default:
                title = root;
        }
        return title + rest.replace("/", " / ");
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }
}
