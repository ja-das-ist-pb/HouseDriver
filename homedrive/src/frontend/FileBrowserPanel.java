package frontend;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * 檔案瀏覽面板（My Cloud / Garbage 共用）。
 * 功能：顯示資料夾內容、雙擊進入資料夾、右鍵選單（重新命名 / 移動 / 刪除 / 新增資料夾）、搜尋。
 * 所有網路請求都在背景執行緒做，完成後才更新畫面。
 *
 * rootPath：後端的根資料夾名稱，"mycloud"、"sharewithme" 或 "garbage"
 * readOnly：保留參數（HomePanel 仍會傳入）；實際能做的操作改依每個項目的權限判斷，見「權限判斷」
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
    // 看過的每個項目的權限（owner / edit / read），用來判斷「Shared with me」裡的資料夾能不能新增、上傳
    private final Map<String, String> permissionByPath = new HashMap<>();

    private final DefaultTableModel tableModel = new DefaultTableModel(new Object[]{"Name", "Type", "Size"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    // 表格沒有資料時，在中間顯示說明文字（例如「This folder is empty.」）
    private final JTable table = new JTable(tableModel) {
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getRowCount() == 0 && loaded) {
                paintEmptyMessage(g, this);
            }
        }
    };
    // 可點的路徑（取代原本的 Up）：My Cloud / Docs / 2026，每一段都可以直接點回去
    private final JPanel breadcrumb = new JPanel();
    private static final int MAX_CRUMBS = 5;        // 超過就把中間收成「…」
    private static final int MAX_CRUMB_CHARS = 28;  // 單段名稱太長就截斷（滑過看完整名稱）
    private final JButton backButton = new JButton("Back to results");

    // ---------- 排序（名稱 / 大小）：資料夾一律排在檔案前面 ----------
    private enum SortKey { NAME, SIZE }

    private SortKey sortKey = SortKey.NAME;
    private boolean ascending = true;
    private final JButton sortButton = new JButton();

    private static final int COL_NAME = 0;
    private static final int COL_TYPE = 1;
    private static final int COL_SIZE = 2;
    private static final int ROW_HEIGHT = 40;

    private int hoverRow = -1;      // 滑鼠所在的列（淡色底）
    private boolean loaded = false; // 第一次載入完成前不顯示「空資料夾」文字

    public FileBrowserPanel(String rootPath, boolean readOnly, UserSession session) {
        this(rootPath, readOnly, session, () -> {});
    }

    public FileBrowserPanel(String rootPath, boolean readOnly, UserSession session, Runnable onUnauthorized) {
        this.rootPath = rootPath;
        this.readOnly = readOnly;
        this.api = session == null ? null : new FilesApi(session);
        this.currentPath = rootPath;
        this.transfer = session == null ? null : new TransferController(
                new TransferApi(APIclient.getBaseUrl()), this,
                () -> isShowing() || SwingUtilities.getWindowAncestor(this) != null ? session.getAccessToken() : null,
                transferStatus::setText, this::reloadView, onUnauthorized);

        setOpaque(false);
        setLayout(new BorderLayout(0, 10));
        add(buildTopBar(), BorderLayout.NORTH);
        add(buildTable(), BorderLayout.CENTER);
        transferStatus.setFont(Theme.font(Font.PLAIN, 12));
        transferStatus.setForeground(Theme.TEXT);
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
                permissionByPath.put(hit.path, hit.item.permission);
            }
            loaded = true;
            applySort();
            fillTable();
            updateHeader();
        });
    }

    /** 跳出輸入視窗，在目前的資料夾新增資料夾（HomePanel 的 New 按鈕會呼叫） */
    public void promptNewFolder() {
        if (api == null || !explainIfNotWritable()) return;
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
        if (transfer == null || !explainIfNotWritable()) return;
        transfer.upload(currentPath, null);
    }

    /** 選一個本機資料夾，整個上傳到目前所在的資料夾（HomePanel 的 New 選單會呼叫） */
    public void promptUploadFolder() {
        if (transfer == null || !explainIfNotWritable()) return;
        transfer.uploadFolder(currentPath);
    }

    /**
     * New 按鈕可能在不能新增的地方被按（搜尋結果、唯讀的分享資料夾、垃圾桶），
     * 這時說明原因，而不是什麼都沒發生。可以新增就回傳 true。
     */
    private boolean explainIfNotWritable() {
        String reason = null;
        if (searchMode) {
            reason = "You are viewing search results. Click \"Exit search\" and open the folder you want to add to.";
        } else if (!canWriteInto(currentPath)) {
            reason = inGarbage(currentPath)
                    ? "Items cannot be added to Garbage. Open a folder in My Cloud first."
                    : "sharewithme".equals(currentPath)
                    ? "Open a shared folder with \"Can edit\" access first."
                    : "You can only view this folder. Ask the owner for \"Can edit\" access, or open a folder in My Cloud.";
        }
        if (reason == null) return true;
        JOptionPane.showMessageDialog(this, reason, "Cannot add here", JOptionPane.INFORMATION_MESSAGE);
        return false;
    }

    // ================= 權限判斷（與後端規則一致） =================
    // My Cloud：自己的，全部可做。
    // Shared with me：Can edit → 開啟、下載、改名、在資料夾內新增 / 上傳；Can view → 只能開啟、下載。
    //   （移動、刪除、分享後端只允許擁有者）
    // Garbage：唯讀，只能還原、永久刪除、下載。

    private static boolean inGarbage(String path) {
        return path.equals("garbage") || path.startsWith("garbage/");
    }

    /** 可以在這個資料夾裡新增資料夾、上傳 */
    private boolean canWriteInto(String folderPath) {
        if (folderPath.equals("mycloud") || folderPath.startsWith("mycloud/")) return true;
        if (folderPath.startsWith("sharewithme/")) {
            return isEditable(permissionByPath.get(folderPath));
        }
        return false; // Shared with me 最上層、Garbage
    }

    private static boolean isEditable(String permission) {
        return "owner".equals(permission) || "edit".equals(permission);
    }

    /** 改名：擁有者或 Can edit，垃圾桶裡不行 */
    private static boolean canRename(Row row) {
        return !inGarbage(row.path) && isEditable(row.entry.permission);
    }

    /** 移動、刪除、分享：只有擁有者、且在 My Cloud 裡 */
    private static boolean ownsInMyCloud(Row row) {
        return row.path.startsWith("mycloud/") && "owner".equals(row.entry.permission);
    }

    /** 只有垃圾桶最上層的項目可以還原（後端規定；資料夾裡的項目要整個資料夾一起還原） */
    private static boolean isTopLevelInGarbage(Row row) {
        return row.path.startsWith("garbage/") && row.path.indexOf('/') == row.path.lastIndexOf('/');
    }

    private static String accessLabel(String permission) {
        if ("edit".equals(permission) || "owner".equals(permission)) return "Can edit";
        if ("read".equals(permission)) return "Can view";
        return "";
    }

    // ================= 畫面建立 =================

    private JComponent buildTopBar() {
        // 左：路徑（可縮）；右：Back to results + Sort（固定寬度，永遠看得到）
        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setOpaque(false);

        breadcrumb.setLayout(new BoxLayout(breadcrumb, BoxLayout.X_AXIS));
        breadcrumb.setOpaque(false);
        breadcrumb.setMinimumSize(new Dimension(0, 32));
        // 寬度改變時重新排路徑，放不下就把中間收成「…」
        breadcrumb.addComponentListener(new java.awt.event.ComponentAdapter() {
            private int lastWidth = -1;

            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (breadcrumb.getWidth() != lastWidth) {
                    lastWidth = breadcrumb.getWidth();
                    rebuildBreadcrumb();
                }
            }
        });
        bar.add(breadcrumb, BorderLayout.CENTER);

        JPanel actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.X_AXIS));
        actions.setOpaque(false);
        bar.add(actions, BorderLayout.EAST);

        Theme.styleText(backButton, Theme.PRIMARY);
        fixSize(backButton, 136, 32);
        backButton.setVisible(false);
        backButton.addActionListener(e -> {
            String query = searchOrigin;
            if (query != null) {
                search(query);
            }
        });
        actions.add(backButton);
        actions.add(Box.createHorizontalStrut(8));

        Theme.styleSecondary(sortButton);
        sortButton.setFont(Theme.font(Font.BOLD, 13));
        sortButton.setBorder(new EmptyBorder(0, 12, 0, 12));
        fixSize(sortButton, 220, 32);
        sortButton.setToolTipText("Change the order of the list");
        sortButton.addActionListener(e -> showSortMenu());
        updateSortButton();
        actions.add(sortButton);
        return bar;
    }

    private static void fixSize(JComponent c, int width, int height) {
        Dimension size = new Dimension(width, height);
        c.setPreferredSize(size);
        c.setMinimumSize(size);
        c.setMaximumSize(size);
    }

    private JComponent buildTable() {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(ROW_HEIGHT);
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(true);
        table.setGridColor(Theme.DIVIDER);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setBackground(Theme.SURFACE);
        table.setSelectionBackground(Theme.NAV_ACTIVE_BG);
        table.setSelectionForeground(Theme.TEXT);
        table.setFillsViewportHeight(true); // 空白處也能點到表格（右鍵「新增資料夾」要用）
        table.setDefaultRenderer(Object.class, new CellRenderer());
        table.getTableHeader().setDefaultRenderer(new HeaderRenderer());
        table.getTableHeader().setPreferredSize(new Dimension(0, 36));
        table.getTableHeader().setReorderingAllowed(false); // 欄位順序固定，避免拖亂
        table.getTableHeader().setBackground(Theme.PAGE_BG);
        // 點 Name / Size 欄位標題也可以排序（與右上角的 Sort 選單同步）
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                // 拖曳欄寬（游標在欄位邊界）時不切換排序
                if (table.getTableHeader().getCursor().getType() == Cursor.E_RESIZE_CURSOR) return;
                int column = table.convertColumnIndexToModel(table.getTableHeader().columnAtPoint(e.getPoint()));
                if (column == COL_NAME) {
                    setSort(SortKey.NAME, sortKey == SortKey.NAME ? !ascending : true);
                } else if (column == COL_SIZE) {
                    setSort(SortKey.SIZE, sortKey == SortKey.SIZE ? !ascending : false);
                }
            }
        });
        table.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                setHoverRow(table.rowAtPoint(e.getPoint()));
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                setHoverRow(-1);
            }
        });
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
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Theme.SURFACE);
        scroll.getVerticalScrollBar().setUnitIncrement(ROW_HEIGHT);
        scroll.getVerticalScrollBar().setUI(new SlimScrollBarUI());
        scroll.getVerticalScrollBar().setPreferredSize(new Dimension(10, 0));
        scroll.getHorizontalScrollBar().setUI(new SlimScrollBarUI());
        // 標題列右上角（捲軸上方）與標題同色，不留一塊系統灰
        JPanel corner = new JPanel();
        corner.setBackground(Theme.PAGE_BG);
        corner.setBorder(new MatteBorder(0, 0, 1, 0, Theme.BORDER));
        scroll.setCorner(JScrollPane.UPPER_RIGHT_CORNER, corner);
        // 白色卡片（1px 邊框）包住清單
        JPanel card = new Theme.CardPanel(new BorderLayout());
        card.setBorder(new EmptyBorder(1, 1, 1, 1));
        card.add(scroll, BorderLayout.CENTER);
        return card;
    }

    private void updateHeader() {
        backButton.setVisible(!searchMode && searchOrigin != null);
        rebuildBreadcrumb();
    }

    /**
     * 路徑列：前面每一層都是可點的連結，目前所在的資料夾是粗體文字（不可點）。
     * 層數超過 MAX_CRUMBS 或寬度放不下時，中間收成「…」，點「…」回到被收起來的最深那一層。
     * 搜尋時：後端是搜尋全部檔案，所以不顯示資料夾路徑（避免誤以為只搜目前資料夾），
     * 改成「Search results for "…"」＋「Exit search」（回到搜尋前的資料夾，等同原本的 Back）。
     */
    private void rebuildBreadcrumb() {
        // 用鍵盤點路徑時，重建會移除原本有焦點的按鈕；記下來，重建後把焦點放回路徑上
        Component focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        boolean hadFocus = focused != null && SwingUtilities.isDescendingFrom(focused, breadcrumb);
        breadcrumb.removeAll();

        if (searchMode) {
            breadcrumb.add(currentCrumb("Search results for \"" + shorten(lastQuery, 24) + "\""));
            breadcrumb.add(Box.createHorizontalStrut(8));
            breadcrumb.add(linkCrumb("Exit search", "Back to " + pretty(currentPath), () -> load(currentPath)));
        } else {
            String[] parts = currentPath.split("/");
            List<String[]> crumbs = new ArrayList<>(); // {顯示文字, 路徑}
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) path.append('/');
                path.append(parts[i]);
                crumbs.add(new String[]{i == 0 ? pretty(parts[0]) : parts[i], path.toString()});
            }
            int n = crumbs.size();
            int available = breadcrumb.getWidth();
            // 先試保留最多層，放不下就逐步收起更多層（最少保留第一層、「…」、目前資料夾）
            int keepTail = n > MAX_CRUMBS ? MAX_CRUMBS - 2 : n - 1;
            while (true) {
                breadcrumb.removeAll();
                addCrumbs(crumbs, keepTail);
                if (available <= 0 || keepTail <= 1
                        || breadcrumb.getPreferredSize().width <= available) {
                    break;
                }
                keepTail--;
            }
            // 收到最少層仍放不下（例如視窗很窄、名稱很長）：把目前資料夾的名稱截到剛好放得下
            int overflow = breadcrumb.getPreferredSize().width - available;
            int count = breadcrumb.getComponentCount();
            if (available > 0 && overflow > 0 && count > 0
                    && breadcrumb.getComponent(count - 1) instanceof JLabel last) {
                fitLabel(last, last.getPreferredSize().width - overflow);
            }
        }

        breadcrumb.revalidate();
        breadcrumb.repaint();
        if (hadFocus) {
            // 焦點放在最後一個連結（再按一次 = 再往上一層，與原本 Up 的鍵盤操作一致）；沒有連結就放到清單
            Component target = table;
            for (Component c : breadcrumb.getComponents()) {
                if (c instanceof JButton) target = c;
            }
            target.requestFocusInWindow();
        }
    }

    /** keepTail = 最後要完整顯示的層數（不含第一層）；比總層數少時，中間收成「…」 */
    private void addCrumbs(List<String[]> crumbs, int keepTail) {
        int n = crumbs.size();
        List<String[]> shown = new ArrayList<>();
        if (keepTail >= n - 1) {
            shown.addAll(crumbs);
        } else {
            int hiddenEnd = n - keepTail; // 被收起的範圍：1 .. hiddenEnd-1
            shown.add(crumbs.get(0));
            shown.add(new String[]{"…", crumbs.get(hiddenEnd - 1)[1]});
            shown.addAll(crumbs.subList(hiddenEnd, n));
        }
        for (int i = 0; i < shown.size(); i++) {
            if (i > 0) breadcrumb.add(crumbSeparator());
            String[] crumb = shown.get(i);
            boolean current = i == shown.size() - 1;
            breadcrumb.add(current ? currentCrumb(crumb[0])
                    : linkCrumb(crumb[0], "Go to " + pretty(crumb[1]), () -> load(crumb[1])));
        }
    }

    private JButton linkCrumb(String text, String tooltip, Runnable action) {
        // 寬度在版面配置時才計算（加入畫面前量到的字寬會偏小，造成文字被截成「…」）
        JButton link = new JButton(shorten(text, MAX_CRUMB_CHARS)) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(super.getPreferredSize().width + 2, 32);
            }

            @Override
            public Dimension getMinimumSize() {
                return getPreferredSize();
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        Theme.styleText(link, Theme.PRIMARY);
        link.setFont(Theme.font(Font.PLAIN, 15));
        link.setBorder(new EmptyBorder(0, 6, 0, 6));
        link.setToolTipText(tooltip); // 「…」或被截斷的名稱，滑過可看完整路徑
        link.addActionListener(e -> action.run());
        return link;
    }

    private JLabel currentCrumb(String text) {
        // 搜尋標題已在呼叫端只截斷關鍵字，這裡用較寬的上限，避免把結尾引號截掉
        JLabel label = new JLabel(shorten(text, text.startsWith("Search results for ") ? 60 : MAX_CRUMB_CHARS));
        label.setFont(Theme.font(Font.BOLD, 15));
        label.setForeground(Theme.NAVY);
        label.setBorder(new EmptyBorder(0, 6, 0, 6));
        label.putClientProperty("fullText", text);
        if (!label.getText().equals(text)) {
            label.setToolTipText(text);
        }
        return label;
    }

    /** 依像素寬度截斷標籤文字（以字元為單位，加「…」），滑過顯示完整名稱 */
    private static void fitLabel(JLabel label, int targetWidth) {
        String full = String.valueOf(label.getClientProperty("fullText"));
        Insets insets = label.getInsets();
        FontMetrics fm = label.getFontMetrics(label.getFont());
        int room = targetWidth - insets.left - insets.right;
        int end = full.codePointCount(0, full.length());
        String text = full;
        while (end > 1 && fm.stringWidth(text) > room) {
            end--;
            text = full.substring(0, full.offsetByCodePoints(0, end)) + "…";
        }
        label.setText(text);
        label.setToolTipText(text.equals(full) ? null : full);
    }

    private static JLabel crumbSeparator() {
        JLabel slash = new JLabel("/");
        slash.setFont(Theme.font(Font.PLAIN, 15));
        slash.setForeground(Theme.TEXT_MUTED);
        slash.setBorder(new EmptyBorder(0, 2, 0, 2));
        return slash;
    }

    /** 超過 max 個字就截斷加「…」；以字元（code point）計算，不會把 emoji 切成一半 */
    private static String shorten(String text, int max) {
        if (text.codePointCount(0, text.length()) <= max) return text;
        return text.substring(0, text.offsetByCodePoints(0, max - 1)) + "…";
    }

    // ================= 右鍵選單 =================

    // 顯示條件與原本相同，只換成設計稿的樣式；Delete 放最後並用分隔線隔開，降低誤按
    private void showMenuIfPopup(MouseEvent e) {
        if (!e.isPopupTrigger() || api == null) return;
        int index = table.rowAtPoint(e.getPoint());
        ActionMenu menu = new ActionMenu(ActionMenu.CONTEXT_BG);

        if (index >= 0 && index < rows.size()) {
            table.setRowSelectionInterval(index, index);
            final Row row = rows.get(index);
            boolean fileActions = !row.entry.isFolder() && transfer != null;
            // 資料夾一律有 Open（進入資料夾，與雙擊相同），不論權限按右鍵都有反應
            if (row.entry.isFolder()) {
                menu.addAction("menu_open", "Open", () -> load(row.path, searchMode ? lastQuery : searchOrigin));
            }
            if (inGarbage(row.path)) {
                // 垃圾桶：還原 / 下載 / 永久刪除（永久刪除放最後、用分隔線隔開，並再確認一次）
                if (isTopLevelInGarbage(row)) {
                    menu.addAction("menu_restore", "Restore", () -> promptRestore(row));
                }
                if (fileActions) {
                    menu.addAction("menu_download", "Download", () -> transfer.download(row.entry.id, row.entry.name));
                }
                menu.addDivider();
                menu.addAction("menu_delete", "Delete permanently", () -> promptDeletePermanently(row));
            } else {
                if (fileActions) {
                    menu.addAction("menu_open", "Open", () -> transfer.openFile(row.entry.id, row.entry.name));
                }
                if (canRename(row)) {
                    menu.addAction("menu_rename", "Rename", () -> promptRename(row));
                }
                if (ownsInMyCloud(row)) {
                    menu.addAction("menu_move", "Move to...", () -> promptMove(row));
                }
                if (fileActions) {
                    menu.addAction("menu_download", "Download", () -> transfer.download(row.entry.id, row.entry.name));
                }
                if (fileActions && canRename(row)) {
                    // 擁有者或 Can edit：用本機檔案覆蓋內容（Open 改完的檔案可以用這個存回雲端）
                    menu.addAction("menu_upload_file", "Upload new version",
                            () -> transfer.replaceFile(row.entry.id, row.entry.name));
                }
                if (ownsInMyCloud(row) && transfer != null) {
                    menu.addAction("menu_share", "Shared", () -> promptShare(row));
                }
                if (ownsInMyCloud(row)) {
                    menu.addDivider();
                    menu.addAction("menu_delete", "Delete", () -> promptDelete(row));
                }
            }
        } else {
            table.clearSelection();
            if (searchMode || !canWriteInto(currentPath)) return;
            menu.addAction("menu_new_folder", "New folder", this::promptNewFolder);
            if (transfer != null) {
                menu.addAction("menu_upload_file", "Upload a file", this::promptUpload);
                menu.addAction("menu_upload_folder", "Upload a folder", this::promptUploadFolder);
            }
        }
        if (menu.getComponentCount() == 0) return;
        menu.show(e.getComponent(), e.getX(), e.getY());
    }

    // ================= 排序 =================

    private void showSortMenu() {
        ActionMenu menu = new ActionMenu(ActionMenu.CONTEXT_BG);
        menu.addChoice("Name (A to Z)", sortKey == SortKey.NAME && ascending, () -> setSort(SortKey.NAME, true));
        menu.addChoice("Name (Z to A)", sortKey == SortKey.NAME && !ascending, () -> setSort(SortKey.NAME, false));
        menu.addChoice("Size (largest first)", sortKey == SortKey.SIZE && !ascending, () -> setSort(SortKey.SIZE, false));
        menu.addChoice("Size (smallest first)", sortKey == SortKey.SIZE && ascending, () -> setSort(SortKey.SIZE, true));
        Dimension size = menu.getPreferredSize();
        menu.show(sortButton, sortButton.getWidth() - size.width, sortButton.getHeight() + 4);
    }

    private void setSort(SortKey key, boolean ascendingOrder) {
        sortKey = key;
        ascending = ascendingOrder;
        updateSortButton();
        applySort();
        fillTable();
    }

    private void updateSortButton() {
        String text = sortKey == SortKey.NAME
                ? (ascending ? "Name (A to Z)" : "Name (Z to A)")
                : (ascending ? "Size (smallest first)" : "Size (largest first)");
        sortButton.setText("Sort: " + text);
        table.getTableHeader().repaint();
    }

    /** 依目前的排序方式重排 rows；資料夾一律排在檔案前面 */
    private void applySort() {
        Comparator<Row> byName = Comparator.comparing(r -> r.entry.name, String.CASE_INSENSITIVE_ORDER);
        Comparator<Row> order;
        if (sortKey == SortKey.NAME) {
            order = ascending ? byName : byName.reversed();
        } else {
            // 資料夾沒有大小：依大小排序時，資料夾維持名稱 A to Z，只有檔案依大小排
            Comparator<Row> bySize = Comparator.comparingLong(r -> r.entry.isFolder() ? 0 : r.entry.size);
            order = (ascending ? bySize : bySize.reversed()).thenComparing(byName);
        }
        Comparator<Row> foldersFirst = Comparator.comparing(r -> !r.entry.isFolder());
        // 同名項目（搜尋結果中不同位置）再依完整路徑排，順序固定
        Comparator<Row> byPath = Comparator.comparing(r -> r.path, String.CASE_INSENSITIVE_ORDER);
        rows.sort(foldersFirst.thenComparing(order).thenComparing(byPath));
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

    private void promptRestore(Row row) {
        final String id = row.entry.id;
        final String name = row.entry.name;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                api.restore(id);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    transferStatus.setText("\"" + name + "\" was restored to its original folder.");
                    reloadView();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    String detail = cause instanceof FilesApi.ApiException ae ? ae.getDetail() : null;
                    if (detail != null && detail.startsWith("Original folder")) {
                        // 原本的資料夾已被刪除（在垃圾桶裡或已永久刪除）
                        JOptionPane.showMessageDialog(FileBrowserPanel.this,
                                "Cannot restore \"" + name + "\": the folder it was deleted from is no longer in My Cloud.\n"
                                        + "If that folder is in Garbage, restore it first.",
                                "Restore", JOptionPane.WARNING_MESSAGE);
                    } else if (detail != null && detail.startsWith("Original location")) {
                        // 後端沒有記錄原本的位置，無法自動還原
                        JOptionPane.showMessageDialog(FileBrowserPanel.this,
                                "Cannot restore \"" + name + "\": its original location was not recorded.\n"
                                        + "Download it from Garbage and upload it again where you need it.",
                                "Restore", JOptionPane.WARNING_MESSAGE);
                    } else if (cause instanceof FilesApi.ApiException ae && ae.getStatus() == 409) {
                        JOptionPane.showMessageDialog(FileBrowserPanel.this,
                                "Cannot restore \"" + name + "\": its original folder already has an item with this name.\n"
                                        + "Rename or move that item first, then try again.",
                                "Restore", JOptionPane.WARNING_MESSAGE);
                    } else {
                        showError(cause);
                    }
                }
            }
        }.execute();
    }

    /** 分享設定：新增分享、修改權限（同一個人再設定一次）、移除存取 */
    private void promptShare(Row row) {
        ShareDialog.Result result = ShareDialog.show(this, row.entry.name);
        if (result == null) return;
        transfer.shareWith(row.path, result.username(), result.permission());
    }

    private void promptDeletePermanently(Row row) {
        // 與其他視窗同樣式；預設焦點在 Cancel，按 Enter 不會誤刪
        boolean confirmed = ConfirmDialog.show(this, "Delete permanently",
                "Permanently delete \"" + row.entry.name + "\"?",
                (row.entry.isFolder() ? "Everything inside it will be deleted too. " : "")
                        + "This cannot be undone.",
                "Delete permanently");
        if (!confirmed) return;
        final String id = row.entry.id;
        final String name = row.entry.name;
        async(() -> {
            api.deletePermanently(id);
            return Boolean.TRUE;
        }, ok -> {
            transferStatus.setText("\"" + name + "\" was permanently deleted.");
            reloadView();
        });
    }

    private void promptMove(Row row) {
        final String destination = pickDestination(row);
        if (destination == null) return;
        final String id = row.entry.id;
        final String name = row.entry.name;
        async(() -> {
            api.move(id, destination);
            return Boolean.TRUE;
        }, ok -> {
            // 告訴使用者移到哪裡，方便確認
            transferStatus.setText("Moved \"" + name + "\" to " + pretty(destination) + ".");
            reloadView();
        });
    }

    /**
     * 「Move to」視窗：選擇目的資料夾（只能是 My Cloud 裡的資料夾，後端規定）。取消則回傳 null。
     * 上方是可點的路徑（不再有 Up）；單擊資料夾 = 選它當目的地，雙擊或 Enter = 進入資料夾。
     * 主要按鈕直接寫出目的地（Move into "Photos" / Move here），避免移到錯的地方；
     * 已經在該資料夾時按鈕停用並顯示 Already here。這裡的請求量很小，直接在視窗內同步呼叫。
     */
    private String pickDestination(Row moving) {
        final String[] chosen = {null};
        final String[] folder = {"mycloud"};
        int slash = moving.path.lastIndexOf('/');
        final String currentParent = slash > 0 ? moving.path.substring(0, slash) : moving.path;
        final String movingPath = moving.path;

        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog dialog = new JDialog(owner, "Move \"" + moving.entry.name + "\"",
                Dialog.ModalityType.APPLICATION_MODAL);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(Theme.SURFACE);
        content.setBorder(new EmptyBorder(16, 16, 16, 16));
        dialog.setContentPane(content);

        JLabel title = new JLabel("Choose a destination folder");
        title.setFont(Theme.font(Font.BOLD, 15));
        title.setForeground(Theme.NAVY);
        JPanel path = new JPanel();
        path.setLayout(new BoxLayout(path, BoxLayout.X_AXIS));
        path.setOpaque(false);
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        top.add(title, BorderLayout.NORTH);
        top.add(path, BorderLayout.CENTER);

        DefaultListModel<FilesApi.FileEntry> model = new DefaultListModel<>();
        JList<FilesApi.FileEntry> list = new JList<>(model) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getModel().getSize() == 0) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setFont(Theme.font(Font.PLAIN, 13));
                    g2.setColor(Theme.TEXT_MUTED);
                    String text = "No folders inside this folder.";
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(text, Math.max(12, (getWidth() - fm.stringWidth(text)) / 2), 40);
                    g2.dispose();
                }
            }
        };
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(36);
        final Icon folderIcon = ActionMenu.icon("menu_upload_folder", 20);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(l, value, index, isSelected, false);
                setText(((FilesApi.FileEntry) value).name);
                setIcon(folderIcon);
                setIconTextGap(10);
                setFont(Theme.font(isSelected ? Font.BOLD : Font.PLAIN, 14));
                setForeground(Theme.TEXT);
                setBackground(isSelected ? Theme.NAV_ACTIVE_BG : Theme.SURFACE);
                setBorder(new EmptyBorder(0, 12, 0, 12));
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(new MatteBorder(1, 1, 1, 1, Theme.BORDER));
        scroll.getViewport().setBackground(Theme.SURFACE);

        JLabel hint = new JLabel("Click a folder to select it. Double-click to open it.");
        hint.setFont(Theme.font(Font.PLAIN, 12));
        hint.setForeground(Theme.TEXT_MUTED);
        JButton cancel = new JButton("Cancel");
        Theme.styleSecondary(cancel);
        fixSize(cancel, 96, 36);
        JButton move = new JButton();
        Theme.stylePrimary(move);
        fixSize(move, 240, 36);

        // 目的地 = 有選資料夾就是那個資料夾，沒選就是目前開著的資料夾
        Runnable updateButton = () -> {
            FilesApi.FileEntry selected = list.getSelectedValue();
            String target = selected == null ? folder[0] : folder[0] + "/" + selected.name;
            boolean already = target.equals(currentParent);
            String text = already ? "Already here" : "Move here";
            if (!already && selected != null) {
                // 依按鈕實際寬度截斷資料夾名稱，保留結尾引號
                FontMetrics fm = move.getFontMetrics(move.getFont());
                int room = 240 - 32;
                String name = selected.name;
                int end = name.codePointCount(0, name.length());
                text = "Move into \"" + name + "\"";
                while (end > 1 && fm.stringWidth(text) > room) {
                    end--;
                    text = "Move into \"" + name.substring(0, name.offsetByCodePoints(0, end)) + "…\"";
                }
            }
            move.setText(text);
            move.setEnabled(!already);
            move.setToolTipText(already ? "The item is already in this folder" : "Move to " + pretty(target));
        };
        final java.util.function.BooleanSupplier[] reload = new java.util.function.BooleanSupplier[1];
        Consumer<String> openFolder = target -> {
            String previous = folder[0];
            folder[0] = target;
            if (!reload[0].getAsBoolean()) {
                folder[0] = previous; // 進不去（已被刪除、連不到後端）：留在原本的資料夾
            }
        };
        // 讀取失敗時不改畫面並回傳 false，避免路徑停在打不開的資料夾、按鈕卻指向它
        reload[0] = () -> {
            List<FilesApi.FileEntry> folders = new ArrayList<>();
            try {
                for (FilesApi.FileEntry e : api.list(folder[0])) {
                    // 不能把資料夾移進自己裡面，所以不列出自己
                    if (e.isFolder() && !(folder[0] + "/" + e.name).equals(movingPath)) {
                        folders.add(e);
                    }
                }
            } catch (Exception ex) {
                showError(ex);
                return false;
            }
            model.clear();
            for (FilesApi.FileEntry e : folders) model.addElement(e);
            // 可點的路徑；超過 4 層時中間收成「…」
            path.removeAll();
            String[] parts = folder[0].split("/");
            List<String[]> crumbs = new ArrayList<>();
            StringBuilder p = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) p.append('/');
                p.append(parts[i]);
                crumbs.add(new String[]{i == 0 ? pretty(parts[0]) : parts[i], p.toString()});
            }
            if (crumbs.size() > 4) {
                List<String[]> shortList = new ArrayList<>();
                shortList.add(crumbs.get(0));
                shortList.add(new String[]{"\u2026", crumbs.get(crumbs.size() - 3)[1]});
                shortList.addAll(crumbs.subList(crumbs.size() - 2, crumbs.size()));
                crumbs = shortList;
            }
            // 放不下就只留「第一層 / … / 目前資料夾」，再不夠就截短目前資料夾名稱（目前資料夾一定看得到）
            int available = path.getWidth() > 0 ? path.getWidth() : 472;
            addDialogCrumbs(path, crumbs, openFolder);
            if (path.getPreferredSize().width > available && crumbs.size() > 2) {
                List<String[]> minimal = new ArrayList<>();
                minimal.add(crumbs.get(0));
                minimal.add(new String[]{"…", crumbs.get(crumbs.size() - 2)[1]});
                minimal.add(crumbs.get(crumbs.size() - 1));
                addDialogCrumbs(path, minimal, openFolder);
            }
            int overflow = path.getPreferredSize().width - available;
            Component last = path.getComponent(path.getComponentCount() - 1);
            if (overflow > 0 && last instanceof JLabel label) {
                fitLabel(label, label.getPreferredSize().width - overflow);
            }
            path.revalidate();
            path.repaint();
            list.clearSelection();
            updateButton.run();
            return true;
        };

        list.addListSelectionListener(e -> updateButton.run());
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                // 點到清單空白處時取消選取（JList 預設會選到最後一列，容易移錯地方）
                int index = list.locationToIndex(e.getPoint());
                if (index < 0 || !list.getCellBounds(index, index).contains(e.getPoint())) {
                    list.clearSelection();
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                FilesApi.FileEntry selected = list.getSelectedValue();
                if (e.getClickCount() == 2 && selected != null) {
                    openFolder.accept(folder[0] + "/" + selected.name);
                }
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "openFolder");
        list.getActionMap().put("openFolder", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                FilesApi.FileEntry selected = list.getSelectedValue();
                if (selected != null) openFolder.accept(folder[0] + "/" + selected.name);
            }
        });
        move.addActionListener(e -> {
            FilesApi.FileEntry selected = list.getSelectedValue();
            chosen[0] = selected == null ? folder[0] : folder[0] + "/" + selected.name;
            dialog.dispose();
        });
        cancel.addActionListener(e -> dialog.dispose());
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(move);
        JPanel bottom = new JPanel(new BorderLayout(0, 10));
        bottom.setOpaque(false);
        bottom.add(hint, BorderLayout.NORTH);
        bottom.add(buttons, BorderLayout.SOUTH);

        content.add(top, BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setSize(520, 480);
        dialog.setLocationRelativeTo(this);

        // Enter：焦點在清單時是「進入資料夾」（清單自己的設定優先），其他地方是按主要按鈕
        dialog.getRootPane().setDefaultButton(move);
        reload[0].getAsBoolean();
        dialog.setVisible(true); // 會等到視窗關閉才繼續
        return chosen[0];
    }

    /** Move 視窗的路徑：前面各層可點、最後一層（目前資料夾）粗體 */
    private void addDialogCrumbs(JPanel path, List<String[]> crumbs, Consumer<String> openFolder) {
        path.removeAll();
        for (int i = 0; i < crumbs.size(); i++) {
            if (i > 0) path.add(crumbSeparator());
            String[] c = crumbs.get(i);
            if (i == crumbs.size() - 1) {
                path.add(currentCrumb(c[0]));
            } else {
                final String target = c[1];
                path.add(linkCrumb(c[0], "Go to " + pretty(target), () -> openFolder.accept(target)));
            }
        }
    }

    // ================= 載入與顯示 =================

    private void load(String path) {
        load(path, searchOrigin); // 在資料夾裡操作時，維持原本的「回到搜尋結果」
    }

    private void load(String path, String origin) {
        if (api == null) return;
        // Shared with me 裡的資料夾：每次進入都向後端重新確認「這個資料夾本身」的權限
        // （擁有者可能剛改過權限，或是從搜尋結果、路徑直接跳進來，之前沒記錄過）
        final String[] folderPermission = {null};
        async(() -> {
            List<FilesApi.FileEntry> items = api.list(path);
            int slash = path.lastIndexOf('/');
            if (path.startsWith("sharewithme/") && slash > 0) {
                String name = path.substring(slash + 1);
                for (FilesApi.FileEntry e : api.list(path.substring(0, slash))) {
                    if (e.name.equals(name)) folderPermission[0] = e.permission;
                }
            }
            return items;
        }, items -> {
            if (path.startsWith("sharewithme/")) {
                permissionByPath.put(path, folderPermission[0]);
            }
            currentPath = path;
            searchMode = false;
            searchOrigin = origin;
            rows.clear();
            for (FilesApi.FileEntry e : items) {
                rows.add(new Row(e, path + "/" + e.name));
                permissionByPath.put(path + "/" + e.name, e.permission);
            }
            loaded = true;
            // 資料夾排前面，同類依目前選的排序方式（預設名稱 A to Z，與原本相同）
            applySort();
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
        // Shared with me 多一欄「Access」：Can view / Can edit，讓使用者知道自己能做什麼
        boolean showAccess = !searchMode && currentPath.startsWith("sharewithme");
        tableModel.setColumnIdentifiers(searchMode
                ? new Object[]{"Name", "Type", "Size", "Location"}
                : showAccess
                ? new Object[]{"Name", "Type", "Size", "Access"}
                : new Object[]{"Name", "Type", "Size"});
        tableModel.setRowCount(0);
        hoverRow = -1;
        // 欄寬：名稱最寬，類型、大小固定窄欄
        var columns = table.getColumnModel();
        columns.getColumn(COL_NAME).setPreferredWidth(420);
        columns.getColumn(COL_TYPE).setPreferredWidth(140);
        columns.getColumn(COL_SIZE).setPreferredWidth(110);
        if (searchMode) {
            columns.getColumn(3).setPreferredWidth(260);
        } else if (showAccess) {
            columns.getColumn(3).setPreferredWidth(140);
        }
        for (Row row : rows) {
            FilesApi.FileEntry e = row.entry;
            String type = typeLabel(e);
            String size = e.isFolder() ? "—" : formatSize(e.size);
            if (searchMode) {
                int slash = row.path.lastIndexOf('/');
                String location = slash > 0 ? row.path.substring(0, slash) : row.path;
                tableModel.addRow(new Object[]{e.name, type, size, pretty(location)});
            } else if (showAccess) {
                tableModel.addRow(new Object[]{e.name, type, size, accessLabel(e.permission)});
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

    /** 類型欄：資料夾 → Folder；檔案 → 副檔名（例如 DOCX），沒有副檔名 → File */
    private static String typeLabel(FilesApi.FileEntry e) {
        if (e.isFolder()) return "Folder";
        String name = e.name == null ? "" : e.name;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1 && name.length() - dot <= 8) {
            return name.substring(dot + 1).toUpperCase(Locale.ROOT) + " file";
        }
        return "File";
    }

    private void setHoverRow(int row) {
        if (row != hoverRow) {
            hoverRow = row;
            table.repaint();
        }
    }

    /** 清單是空的時候，說明目前狀態（而不是只留一片空白） */
    private void paintEmptyMessage(Graphics g, JComponent c) {
        String message;
        if (searchMode) {
            message = "No files or folders match \"" + lastQuery + "\".";
        } else if ("garbage".equals(currentPath)) {
            message = "Garbage is empty.";
        } else if ("sharewithme".equals(currentPath)) {
            message = "Nothing has been shared with you yet.";
        } else {
            message = "This folder is empty.";
        }
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.applyDesktopTextHints(g2);
        g2.setFont(Theme.font(Font.PLAIN, 14));
        g2.setColor(Theme.TEXT_MUTED);
        FontMetrics fm = g2.getFontMetrics();
        Rectangle view = c.getVisibleRect();
        int x = view.x + (view.width - fm.stringWidth(message)) / 2;
        int y = view.y + Math.min(view.height / 2, 96);
        g2.drawString(message, x, y);
        g2.dispose();
    }

    /** 表格內容：名稱欄有檔案 / 資料夾圖示；大小靠右對齊方便比較；滑過的列淡色底 */
    private class CellRenderer extends DefaultTableCellRenderer {
        private final Icon folderIcon = ActionMenu.icon("menu_upload_folder", 20);
        private final Icon fileIcon = ActionMenu.icon("menu_upload_file", 20);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, false, row, column);
            int modelColumn = t.convertColumnIndexToModel(column);
            boolean nameColumn = modelColumn == COL_NAME;

            setBackground(isSelected ? Theme.NAV_ACTIVE_BG : (row == hoverRow ? Theme.NAV_HOVER_BG : Theme.SURFACE));
            setForeground(nameColumn ? Theme.TEXT : Theme.TEXT_MUTED);
            setFont(Theme.font(nameColumn && isSelected ? Font.BOLD : Font.PLAIN, nameColumn ? 14 : 13));
            setHorizontalAlignment(modelColumn == COL_SIZE ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setBorder(new EmptyBorder(0, nameColumn ? 16 : 12, 0, modelColumn == COL_SIZE ? 24 : 12));

            Icon icon = null;
            if (nameColumn && row >= 0 && row < rows.size()) {
                icon = rows.get(row).entry.isFolder() ? folderIcon : fileIcon;
                // 名稱太長被截斷時，滑過可看完整名稱
                String text = String.valueOf(value);
                int available = t.getColumnModel().getColumn(column).getWidth() - 16 - 20 - 12 - 12;
                setToolTipText(getFontMetrics(getFont()).stringWidth(text) > available ? text : null);
            } else {
                setToolTipText(null);
            }
            setIcon(icon);
            setIconTextGap(12);
            return this;
        }
    }

    /** 欄位標題：小字、灰色；目前排序的欄位顯示箭頭 */
    private class HeaderRenderer implements TableCellRenderer {
        private final JLabel label = new JLabel();

        HeaderRenderer() {
            label.setOpaque(true);
            label.setBackground(Theme.PAGE_BG);
            label.setFont(Theme.font(Font.BOLD, 12));
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            int modelColumn = t.convertColumnIndexToModel(column);
            String text = String.valueOf(value);
            boolean sorted = (modelColumn == COL_NAME && sortKey == SortKey.NAME)
                    || (modelColumn == COL_SIZE && sortKey == SortKey.SIZE);
            if (sorted) {
                text += ascending ? "  ↑" : "  ↓";
            }
            label.setText(text);
            label.setForeground(sorted ? Theme.PRIMARY : Theme.TEXT_MUTED);
            label.setHorizontalAlignment(modelColumn == COL_SIZE ? SwingConstants.RIGHT : SwingConstants.LEFT);
            label.setBorder(new CompoundBorder(
                    new MatteBorder(0, 0, 1, 0, Theme.BORDER),
                    new EmptyBorder(0, modelColumn == COL_NAME ? 16 + 20 + 12 : 12, 0, modelColumn == COL_SIZE ? 24 : 12)));
            boolean sortable = modelColumn == COL_NAME || modelColumn == COL_SIZE;
            label.setToolTipText(sortable ? "Click to sort" : null);
            return label;
        }
    }

    /** 細捲軸：沒有上下箭頭，只有灰色拉桿，滑過時加深 */
    private static class SlimScrollBarUI extends javax.swing.plaf.basic.BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            trackColor = Theme.SURFACE;
            thumbColor = Theme.BORDER;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        private static JButton zeroButton() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            return b;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle bounds) {
            g.setColor(Theme.SURFACE);
            g.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle t) {
            if (t.isEmpty() || !scrollbar.isEnabled()) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(isThumbRollover() || isDragging ? Theme.TEXT_MUTED : Theme.BORDER);
            boolean vertical = scrollbar.getOrientation() == JScrollBar.VERTICAL;
            int x = t.x + (vertical ? 2 : 0), y = t.y + (vertical ? 0 : 2);
            int w = vertical ? t.width - 4 : t.width, h = vertical ? t.height : t.height - 4;
            g2.fillRoundRect(x, y, w, h, 6, 6);
            g2.dispose();
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }
}
