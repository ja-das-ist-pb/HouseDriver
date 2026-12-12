package frontend;

import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.Component;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Connect the existing Swing buttons to these methods; no extra JFrame is created. */
public final class TransferController {
    private final TransferApi api;
    private final Component parent;
    private final Supplier<String> tokenSupplier;
    private final Consumer<String> status;
    private final Runnable refreshFiles;
    private final Runnable onUnauthorized;
    private final JButton[] buttons;
    private boolean busy;

    public TransferController(TransferApi api, Component parent, Supplier<String> tokenSupplier,
                              Consumer<String> status, Runnable refreshFiles,
                              Runnable onUnauthorized, JButton... buttons) {
        this.api = Objects.requireNonNull(api);
        this.parent = parent;
        this.tokenSupplier = Objects.requireNonNull(tokenSupplier);
        this.status = Objects.requireNonNull(status);
        this.refreshFiles = Objects.requireNonNull(refreshFiles);
        this.onUnauthorized = Objects.requireNonNull(onUnauthorized);
        this.buttons = buttons.clone();
    }

    /** Call on the EDT. Pass folderPath OR folderId (not both). */
    public void upload(String folderPath, String folderId) {
        requireEdt();
        if (busy) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        Path source = chooser.getSelectedFile().toPath();
        start("Uploading...", "Upload successful", true,
                token -> api.upload(token, source, folderPath, folderId));
    }

    /** 上傳整個資料夾到 folderPath（例如 mycloud/Photos）。Call on the EDT. */
    public void uploadFolder(String folderPath) {
        requireEdt();
        if (busy) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Upload a folder");
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        Path source = chooser.getSelectedFile().toPath();
        String name = source.getFileName() == null ? source.toString() : source.getFileName().toString();
        start("Uploading folder...", "Folder uploaded: " + name, true,
                token -> api.uploadFolder(token, source, folderPath));
    }

    /** Only pass a selected file (not a folder), with its ID and name from GET /files. */
    public void download(String fileId, String fileName) {
        requireEdt();
        if (busy) return;
        if (fileId == null || fileId.isBlank() || !safeFilename(fileName)) {
            error("Please select a valid file.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        Path folder = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        Path destination = folder.resolve(fileName).normalize();
        if (!folder.equals(destination.getParent()) || Files.isDirectory(destination)) {
            error("Invalid destination file.");
            return;
        }
        boolean overwrite = Files.exists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (overwrite && JOptionPane.showConfirmDialog(parent,
                "Replace existing file?\n" + destination, "Confirm overwrite",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        start("Downloading...", "Download successful: " + fileName, false,
                token -> api.download(token, fileId, destination, overwrite));
    }

    // NEW: Open a downloaded temporary copy using the system default application.
    public void openFile(String fileId, String fileName) {
        requireEdt();
        if (busy) return;
        if (fileId == null || fileId.isBlank() || !safeFilename(fileName)) {
            error("Please select a valid file.");
            return;
        }
        // Restrict direct opening to common document and media formats.
        if (!fileName.matches("(?i).+\\.(txt|pdf|png|jpg|jpeg|gif|bmp|webp|docx|xlsx|pptx|csv|mp3|mp4|wav)")) {
            error("This file type cannot be opened directly. Use Download instead.");
            return;
        }
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            error("Opening files is not supported.");
            return;
        }
        start("Opening file...", "File opened: " + fileName, false, token -> {
            Path folder = Files.createTempDirectory("housedriver-open-");
            Path file = folder.resolve(fileName);
            folder.toFile().deleteOnExit();
            file.toFile().deleteOnExit();
            api.download(token, fileId, file, false);
            Desktop.getDesktop().open(file.toFile());
        });
    }

    /** remotePath is the full mycloud path, NOT the item ID or a local disk path. */
    public void share(String remotePath, String permissionOfSelectedItem) {
        requireEdt();
        if (busy) return;
        if (remotePath == null || !remotePath.startsWith("mycloud/")
                || !"owner".equals(permissionOfSelectedItem)) {
            error("Select an item you own in mycloud.");
            return;
        }
        String username = JOptionPane.showInputDialog(parent, "Share with username:");
        if (username == null) return;
        String recipient = username.strip();
        if (!recipient.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            error("Invalid username.");
            return;
        }
        String[] options = {"read", "edit"};
        Object selection = JOptionPane.showInputDialog(parent, "Choose permission:", "Share",
                JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (selection == null) return;
        start("Sharing...", "Share successful", false,
                token -> api.share(token, remotePath, recipient, selection.toString()));
    }

    /**
     * 分享設定（新的分享視窗會呼叫）：permission 是 read / edit / none（none = 移除對方的存取）。
     * remotePath 是 mycloud 底下的完整路徑。Call on the EDT.
     */
    public void shareWith(String remotePath, String recipient, String permission) {
        requireEdt();
        if (busy) return;
        if (remotePath == null || !remotePath.startsWith("mycloud/")) {
            error("Select an item you own in mycloud.");
            return;
        }
        String name = remotePath.substring(remotePath.lastIndexOf('/') + 1);
        String done = switch (permission) {
            case "inherit" -> "Stopped sharing \"" + name + "\" with " + recipient;
            case "none" -> "Blocked " + recipient + " from \"" + name + "\"";
            case "edit" -> "Shared \"" + name + "\" with " + recipient + " (Can edit)";
            default -> "Shared \"" + name + "\" with " + recipient + " (Can view)";
        };
        start("Updating sharing...", done, false, token -> {
            try {
                api.share(token, remotePath, recipient, permission);
            } catch (TransferApi.ApiException ex) {
                // 分享專用的說明（共用的錯誤訊息太籠統）；401 交給 start() 處理登出
                if (ex.statusCode() == 400) {
                    throw new IOException("You can't share an item with yourself.");
                }
                if (ex.statusCode() == 404) {
                    throw new IOException("No account named \"" + recipient + "\". Check the spelling; usernames are case-sensitive.");
                }
                throw ex;
            }
        });
    }

    /**
     * 上傳新版本：選一個本機檔案覆蓋雲端檔案的內容（雲端檔名不變），覆蓋前再確認一次。
     * 需要擁有者或 Can edit 權限。Call on the EDT.
     */
    public void replaceFile(String fileId, String fileName) {
        requireEdt();
        if (busy) return;
        if (fileId == null || fileId.isBlank()) {
            error("Please select a valid file.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setDialogTitle("Choose the new version of \"" + fileName + "\"");
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        Path source = chooser.getSelectedFile().toPath();
        String chosen = source.getFileName() == null ? source.toString() : source.getFileName().toString();
        // 先檢查檔案，再請使用者確認（避免確認後才說不能用）
        long size;
        try {
            if (!Files.isRegularFile(source) || !Files.isReadable(source)) {
                error("Cannot read \"" + chosen + "\". Choose a file you can open.");
                return;
            }
            size = Files.size(source);
        } catch (IOException e) {
            error("Cannot read \"" + chosen + "\". Choose a file you can open.");
            return;
        }
        if (size > TransferApi.MAX_UPLOAD_BYTES) {
            error("\"" + chosen + "\" is larger than the 100 MiB upload limit.");
            return;
        }
        String emptyWarning = size == 0 ? "Warning: the selected file is empty (0 bytes). " : "";
        boolean confirmed = ConfirmDialog.show(parent, "Upload new version",
                "Replace the contents of \"" + fileName + "\"?",
                emptyWarning + "The current version will be overwritten with \"" + chosen + "\" and cannot be recovered. "
                        + "The name stays \"" + fileName + "\". People it is shared with will see the new version.",
                "Replace");
        if (!confirmed) return;
        start("Uploading new version...", "Updated \"" + fileName + "\" with a new version", true,
                token -> api.replaceContent(token, fileId, source));
    }

    @FunctionalInterface
    private interface Task { void run(String token) throws IOException, InterruptedException; }

    private void start(String working, String success, boolean refresh, Task task) {
        String token = tokenSupplier.get(); // snapshot on EDT
        if (token == null || token.isBlank()) { onUnauthorized.run(); return; }
        busy = true;
        boolean[] previous = new boolean[buttons.length];
        for (int i = 0; i < buttons.length; i++) {
            previous[i] = buttons[i].isEnabled();
            buttons[i].setEnabled(false);
        }
        status.accept(working);
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception { task.run(token); return null; }
            @Override protected void done() {
                busy = false;
                for (int i = 0; i < buttons.length; i++) buttons[i].setEnabled(previous[i]);
                // Never display results or refresh files for a session that has changed.
                if (!Objects.equals(token, tokenSupplier.get())) return;
                try {
                    get();
                    status.accept(success);
                    if (refresh) refreshFiles.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.accept("Operation interrupted");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof TransferApi.ApiException ex && ex.statusCode() == 401) {
                        status.accept("Session expired");
                        onUnauthorized.run();
                        return;
                    }
                    status.accept("Operation failed");
                    error(friendlyError(cause));
                }
            }
        }.execute();
    }

    private static String friendlyError(Throwable cause) {
        if (cause instanceof TransferApi.ApiException ex) {
            return switch (ex.statusCode()) {
                case 400, 422 -> "Invalid request or parameters.";
                case 403 -> "Permission denied.";
                case 404 -> "Item or user not found, or access denied.";
                case 409 -> "An item with the same name already exists.";
                case 413 -> "File exceeds the upload limit.";
                default -> "Backend request failed (HTTP " + ex.statusCode() + ").";
            };
        }
        String message = cause == null ? null : cause.getMessage();
        return message == null || message.isBlank() ? "Network or file operation failed." : message;
    }

    private static boolean safeFilename(String name) {
        if (name == null || name.isBlank() || name.equals(".") || name.equals("..")
                || name.endsWith(".") || name.endsWith(" ")) return false;
        for (char c : name.toCharArray()) if (c < 32 || "<>:\"/\\|?*".indexOf(c) >= 0) return false;
        String stem = name.split("\\.", 2)[0];
        return !stem.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]");
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(parent, message, "HouseDriver", JOptionPane.ERROR_MESSAGE);
    }
    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Call from Swing EDT.");
    }
}
