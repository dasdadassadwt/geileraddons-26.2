package geiler.addons.client.cosmetics;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Pictures of the five new halos on a head, on a dark background like the owner's reference sheet: one sheet per
 * halo (front at three moments, 3/4, from above) and a lineup of all five from the front. Run with the
 * `haloPreview` Gradle task, optional argument: output folder.
 */
public final class HaloPreview {
	private static final int CELL = 420;
	private static final CosmeticStyle[] STYLES = {CosmeticStyle.BROKEN_HALO, CosmeticStyle.CYBER_HALO,
		CosmeticStyle.SPIKED_HALO, CosmeticStyle.ORBITING_RUNES, CosmeticStyle.DUAL_HALO};

	private HaloPreview() { }

	public static void main(String[] args) throws IOException {
		File out = new File(args.length > 0 ? args[0] : "build/cosmetic-previews");
		if (!out.isDirectory() && !out.mkdirs()) throw new IOException("Cannot create " + out);
		String[] views = {"front t=1.0", "front t=2.3", "front t=3.7", "3/4 t=5.1", "above t=6.4"};
		float[][] cams = {{0f, -0.5f, 1.0f}, {0f, -0.5f, 2.3f}, {0f, -0.5f, 3.7f}, {0.7f, -0.3f, 5.1f}, {0.3f, -0.85f, 6.4f}};
		for (CosmeticStyle style : STYLES) {
			BufferedImage image = sheet(views.length, 1);
			Graphics2D g = image.createGraphics();
			for (int c = 0; c < views.length; c++) {
				cell(g, style, cams[c][0], cams[c][1], cams[c][2], c, 0, style.getLabel() + " (" + views[c] + ")");
			}
			g.dispose();
			ImageIO.write(image, "png", new File(out, "halo-" + style.getId() + ".png"));
		}
		BufferedImage lineup = sheet(STYLES.length, 1);
		Graphics2D g = lineup.createGraphics();
		for (int i = 0; i < STYLES.length; i++) cell(g, STYLES[i], 0f, -0.5f, 1.7f, i, 0, STYLES[i].getLabel());
		g.dispose();
		ImageIO.write(lineup, "png", new File(out, "halo-lineup.png"));
	}

	private static BufferedImage sheet(int cols, int rows) {
		BufferedImage image = new BufferedImage(CELL * cols, CELL * rows, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.setColor(new Color(0x23272E));
		g.fillRect(0, 0, image.getWidth(), image.getHeight());
		g.dispose();
		return image;
	}

	private static void cell(Graphics2D g, CosmeticStyle style, float yaw, float pitch, float seconds, int col, int row, String label) {
		List<CosmeticRig.Placement> placements = CosmeticRig.place(
			CosmeticLoadout.of(List.of(CosmeticPiece.of(style))), CosmeticRig.Motion.standing(seconds, 5));
		int[] pixels = CosmeticIconRenderer.render(placements, null, CosmeticIconRenderer.Stand.HEAD, CELL, yaw, pitch, 17f, -8f);
		BufferedImage cell = new BufferedImage(CELL, CELL, BufferedImage.TYPE_INT_ARGB);
		cell.setRGB(0, 0, CELL, CELL, pixels, 0, CELL);
		g.drawImage(cell, col * CELL, row * CELL, null);
		g.setColor(new Color(0xE0E0E0));
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
		g.drawString(label, col * CELL + 8, row * CELL + 20);
	}
}
