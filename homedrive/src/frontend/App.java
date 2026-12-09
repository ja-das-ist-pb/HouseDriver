package frontend;
import javax.swing.SwingUtilities;//要用Swing 工具箱

public class App {
    public static void main(String []args){
            SwingUtilities.invokeLater(() -> {

                MainFrame frame = new MainFrame();
                frame.setVisible(true);
            });
        }

    }


