package geiler.addons.client.cosmetics;

import org.joml.Matrix4f;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Pizza on a Stick sheets on a posed, colored stand-in (arms, lean and head from the real pose code, swing from the
 * real physics): pizza-hero.png (3/4 views), pizza-turnaround.png (front, side, back, top), pizza-slice.png
 * (close-up) and pizza-anim.png (walk, stop, idle, jump over time). Called by the preview renderer.
 */
public final class PizzaRodPreview {
	private static final int SKIN = 0xD9A07E;
	private static final int HAIR = 0x4A2E1E;
	private static final int SHIRT = 0x2B2A30;
	private static final int PANTS = 0x24232A;
	private static final int BG = 0xC9CBD0;

	private PizzaRodPreview() { }

	public static void main(String[] args) throws IOException {
		File out = new File(args.length > 0 ? args[0] : "build/cosmetic-previews");
		if (!out.isDirectory() && !out.mkdirs()) throw new IOException("Cannot create " + out);
		run(out);
	}

	private static VoxelMesh box(int x0, int y0, int z0, int x1, int y1, int z1, int rgb) {
		VoxelGrid g = new VoxelGrid();
		g.box(x0, y0, z0, x1, y1, z1, g.fixed(rgb), 1f);
		return g.mesh(1f);
	}

	private static final VoxelMesh HEAD = headMesh();
	private static final VoxelMesh BODY = box(-4, 0, -2, 4, 12, 2, SHIRT);
	private static final VoxelMesh RIGHT_ARM = armMesh(-3, 1);
	private static final VoxelMesh LEFT_ARM = armMesh(-1, 3);
	private static final VoxelMesh LEG = legMesh();

	private static VoxelMesh headMesh() {
		VoxelGrid g = new VoxelGrid();
		g.box(-4, -8, -4, 4, 0, 4, g.fixed(SKIN), 1f);
		g.box(-4, -8, -4, 4, -6, 4, g.fixed(HAIR), 1f);
		g.box(-4, -6, -4, 4, -3, 4, g.fixed(HAIR), 1f);
		g.box(-3, -6, -4, 3, -3, -3, g.fixed(SKIN), 1f);
		g.box(-3, -4, -4, -1, -3, -3, g.fixed(0x1E1E24), 1f); // eyes
		g.box(1, -4, -4, 3, -3, -3, g.fixed(0x1E1E24), 1f);
		g.box(-1, -2, -4, 1, -1, -3, g.fixed(0x7A2E2E), 1f); // open mouth
		return g.mesh(1f);
	}

	private static VoxelMesh armMesh(int x0, int x1) {
		VoxelGrid g = new VoxelGrid();
		g.box(x0, -2, -2, x1, 7, 2, g.fixed(SHIRT), 1f);
		g.box(x0, 7, -2, x1, 10, 2, g.fixed(SKIN), 1f);
		return g.mesh(1f);
	}

	private static VoxelMesh legMesh() {
		VoxelGrid g = new VoxelGrid();
		g.box(-2, 0, -2, 2, 10, 2, g.fixed(PANTS), 1f);
		g.box(-2, 10, -2, 2, 12, 2, g.fixed(0xE6E6E6), 1f);
		return g.mesh(1f);
	}

	/** Model angles for one frame, computed the way {@link PizzaRodModelPose} does in game. */
	private static List<CosmeticRig.Placement> frame(int id, float seconds, float legSwing) {
		PizzaRodMotion.Pose pose = PizzaRodMotion.pose(id);
		PizzaRodBody.Arms arms = PizzaRodBody.arms(pose.flail(), pose.moving(), pose.air());
		float lean = PizzaRodBody.lean(pose.moving(), pose.air());
		float fwd = 12f * (float) Math.sin(lean);
		float drop = 12f * (1f - (float) Math.cos(lean));
		float w = PizzaRodBody.headWeight(pose.moving(), pose.air());
		float headPitch = PizzaRodBody.headPitch(pose) * w;
		float headYaw = PizzaRodBody.headYaw(pose) * w;
		PizzaRodMotion.setHeadPitch(id, headPitch);
		Matrix4f head = new Matrix4f().translate(0f, drop, -fwd).rotateZYX(0f, headYaw, headPitch);
		List<CosmeticRig.Placement> out = new ArrayList<>();
		out.add(part(HEAD, new Matrix4f(head)));
		out.add(part(BODY, new Matrix4f().translate(0f, drop, -fwd).rotateX(lean)));
		out.add(part(RIGHT_ARM, new Matrix4f().translate(-5f, 2f + drop, -fwd - arms.rightLunge())
			.rotateZYX(arms.rightZ(), arms.rightY(), arms.rightX())));
		out.add(part(LEFT_ARM, new Matrix4f().translate(5f, 2f + drop, -fwd - arms.leftLunge())
			.rotateZYX(arms.leftZ(), arms.leftY(), arms.leftX())));
		out.add(part(LEG, new Matrix4f().translate(-2f, 12f, 0f).rotateX(legSwing)));
		out.add(part(LEG, new Matrix4f().translate(2f, 12f, 0f).rotateX(-legSwing)));
		CosmeticRig.Motion motion = new CosmeticRig.Motion(seconds, id, pose.moving(), pose.air(), 0f, 0f);
		for (CosmeticRig.Placement p : CosmeticRig.place(CosmeticLoadout.of(List.of(CosmeticPiece.of(CosmeticStyle.PIZZA_ROD))), motion)) {
			out.add(new CosmeticRig.Placement(p.anchor(), p.mesh(), new Matrix4f(head).mul(p.transform()), p.color(), p.color2(),
				p.kind(), p.alpha()));
		}
		return out;
	}

	private static CosmeticRig.Placement part(VoxelMesh mesh, Matrix4f m) {
		return new CosmeticRig.Placement(CosmeticRig.Anchor.BODY, mesh, m, 0, 0);
	}

	/** Steps the physics like the game would at 60 fps for [frames] frames: [speed] blocks/s south, airborne height. */
	private static float simulate(int id, float t, double[] pos, int frames, double speed, boolean jump) {
		for (int i = 0; i < frames; i++) {
			t += 1f / 60f;
			pos[2] += speed / 60.0;
			double y = 64;
			if (jump) {
				double s = i / 60.0;
				y = 64 + Math.max(0, 8.4 * s - 16 * s * s);
			}
			PizzaRodMotion.update(id, t, pos[0], y, pos[2], 0f, (float) Math.min(1, speed / 4.3), jump && y > 64.01);
		}
		return t;
	}

	private static BufferedImage cell(int[] pixels, int size) {
		BufferedImage cell = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		cell.setRGB(0, 0, size, size, pixels, 0, size);
		return cell;
	}

	private static BufferedImage sheet(int w, int h) {
		BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.setColor(new Color(BG));
		g.fillRect(0, 0, w, h);
		g.dispose();
		return image;
	}

	public static void run(File out) throws IOException {
		int id = 9090;
		PizzaRodMotion.forget(id);
		double[] pos = {0, 64, 0};
		float t = simulate(id, 0f, pos, 240, 0, false);

		// Hero: three 3/4 views of a standing frame.
		int size = 520;
		float[][] heroViews = {{0.75f, -0.15f}, {-0.6f, -0.1f}, {0.35f, -0.35f}};
		BufferedImage hero = sheet(size * heroViews.length, size);
		Graphics2D g = hero.createGraphics();
		List<CosmeticRig.Placement> standing = frame(id, t, 0f);
		for (int v = 0; v < heroViews.length; v++) {
			g.drawImage(cell(CosmeticIconRenderer.render(standing, null, CosmeticIconRenderer.Stand.NONE, size,
				heroViews[v][0], heroViews[v][1], 11f, 2f), size), v * size, 0, null);
		}
		g.dispose();
		ImageIO.write(hero, "png", new File(out, "pizza-hero.png"));

		// Turnaround: front, side, back, top.
		int tsize = 400;
		float[][] views = {{0f, 0f}, {(float) (Math.PI / 2), 0f}, {(float) Math.PI, 0f}, {0f, (float) (-Math.PI / 2)}};
		String[] names = {"Front", "Side", "Back", "Top"};
		BufferedImage turn = sheet(tsize * views.length, tsize);
		g = turn.createGraphics();
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
		for (int v = 0; v < views.length; v++) {
			g.drawImage(cell(CosmeticIconRenderer.render(standing, null, CosmeticIconRenderer.Stand.NONE, tsize,
				views[v][0], views[v][1], 7.5f, v == 3 ? -6f : 2f), tsize), v * tsize, 0, null);
			g.setColor(new Color(0x303030));
			g.drawString(names[v], v * tsize + 8, 18);
		}
		g.dispose();
		ImageIO.write(turn, "png", new File(out, "pizza-turnaround.png"));

		// Slice close-up: rope, crust, cheese, pepperoni, drips and steam, no player.
		List<CosmeticRig.Placement> slice = new ArrayList<>();
		PizzaRodMotion.Pose still = PizzaRodMotion.Pose.still(0f);
		Matrix4f inverse = PizzaRodRig.slice(CosmeticPiece.of(CosmeticStyle.PIZZA_ROD), still).invert();
		for (CosmeticRig.Placement p : CosmeticRig.place(CosmeticLoadout.of(List.of(CosmeticPiece.of(CosmeticStyle.PIZZA_ROD))),
			CosmeticRig.Motion.standing(1.1f, 3))) {
			if (p.mesh() == PizzaRodModels.HEADBAND || p.mesh() == PizzaRodModels.TIP || p.mesh() == PizzaRodModels.SWEAT_DROP) continue;
			boolean rod = false;
			for (VoxelMesh m : PizzaRodModels.ROD) rod |= p.mesh() == m;
			if (rod) continue;
			slice.add(new CosmeticRig.Placement(p.anchor(), p.mesh(), new Matrix4f(inverse).mul(p.transform()), p.color(), p.color2(),
				p.kind(), p.alpha()));
		}
		float[][] sliceViews = {{0.45f, -0.1f}, {0f, 0f}, {(float) Math.PI, 0f}, {1.45f, 0f}};
		int ssize = 420;
		BufferedImage close = sheet(ssize * sliceViews.length, ssize);
		g = close.createGraphics();
		for (int v = 0; v < sliceViews.length; v++) {
			g.drawImage(cell(CosmeticIconRenderer.render(slice, null, CosmeticIconRenderer.Stand.NONE, ssize,
				sliceViews[v][0], sliceViews[v][1], 30f, 3.5f), ssize), v * ssize, 0, null);
		}
		g.dispose();
		ImageIO.write(close, "png", new File(out, "pizza-slice.png"));

		// Animation: walking, sudden stop, idle, jump; 8 frames each, a side-ish 3/4 view.
		int small = 260;
		int frames = 8;
		String[] rows = {"Walking", "Stopped", "Idle", "Jump"};
		BufferedImage anim = sheet(small * frames, small * rows.length);
		g = anim.createGraphics();
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
		PizzaRodMotion.forget(id);
		pos = new double[] {0, 64, 0};
		t = simulate(id, 0f, pos, 60, 0, false);
		for (int row = 0; row < rows.length; row++) {
			if (row == 0) t = simulate(id, t, pos, 90, 4.3, false);
			if (row == 2) t = simulate(id, t, pos, 240, 0, false);
			for (int f = 0; f < frames; f++) {
				t = switch (row) {
					case 0 -> simulate(id, t, pos, 7, 4.3, false);
					case 3 -> f == 0 ? simulate(id, t, pos, 1, 0, true) : t;
					default -> simulate(id, t, pos, 7, 0, false);
				};
				if (row == 3 && f > 0) {
					// Continue the jump arc frame by frame.
					for (int i = 0; i < 6; i++) {
						t += 1f / 60f;
						double s = (f * 6 + i) / 60.0;
						double y = 64 + Math.max(0, 8.4 * s - 16 * s * s);
						PizzaRodMotion.update(id, t, pos[0], y, pos[2], 0f, 0f, y > 64.01);
					}
				}
				float legs = row == 0 ? (float) Math.sin(t * 9f) * 0.6f : 0f;
				List<CosmeticRig.Placement> p = frame(id, t, legs);
				g.drawImage(cell(CosmeticIconRenderer.render(p, null, CosmeticIconRenderer.Stand.NONE, small,
					1.0f, -0.12f, 5.2f, 2f), small), f * small, row * small, null);
			}
			g.setColor(new Color(0x303030));
			g.drawString(rows[row], 6, row * small + 16);
		}
		g.dispose();
		ImageIO.write(anim, "png", new File(out, "pizza-anim.png"));
		PizzaRodMotion.forget(id);
	}
}
