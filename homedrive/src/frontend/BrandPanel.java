package frontend;
import javax.swing.ImageIcon;//讀圖進來
import javax.swing.JPanel;
import java.awt.Graphics;//「畫筆」：可以在面板上畫線、畫字、畫圖
import java.awt.Image;//圖本身
import java.net.URL;//檔案的位置

public class BrandPanel extends JPanel {

    private Image image;//圖片型態

    public BrandPanel() {

        URL url = getClass().getResource("/images/leftlogin.png");
        //這個類別裡面的方法，以及所在資料夾出發，尋找image
        if (url != null) {
            image = new ImageIcon(url).getImage();//從這個資源讀，再把圖片抓出來

        } else {
            System.out.println("找不到 images/leftlogin.png，...");

        }
    }




    private java.awt.Color edgeColor;

    private java.awt.Color sampleEdgeColor() {
        if (edgeColor == null && image != null) {
            int w = image.getWidth(this), h = image.getHeight(this);
            if (w > 0 && h > 0) {
                java.awt.image.BufferedImage probe = new java.awt.image.BufferedImage(
                        1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics pg = probe.getGraphics();

                pg.drawImage(image, 0, 0, 1, 1, 4, 4, 5, 5, null);
                pg.dispose();
                edgeColor = new java.awt.Color(probe.getRGB(0, 0));
            }
        }
        return edgeColor != null ? edgeColor : Theme.PAGE_BG;
    }

    @Override

    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
         if (image != null) {
            int imageWidth = image.getWidth(this);
            int imageHeight = image.getHeight(this);
            if (imageWidth <= 0 || imageHeight <= 0) {
                return;
            }
            g.setColor(sampleEdgeColor());
            g.fillRect(0, 0, getWidth(), getHeight());

            double scale = Math.min(
                    (double) getWidth() / imageWidth,
                    (double) getHeight() / imageHeight);
            int drawWidth = (int) Math.round(imageWidth * scale);
            int drawHeight = (int) Math.round(imageHeight * scale);
            int x = (getWidth() - drawWidth) / 2;
            int y = (getHeight() - drawHeight) / 2;

            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2.drawImage(image, x, y, drawWidth, drawHeight, this);
            g2.dispose();

        }

    }
}

