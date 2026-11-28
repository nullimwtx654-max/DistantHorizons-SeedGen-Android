package com.seibel.distanthorizons.neoforge.seedgen;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Pre-compiled 3D voxel column templates for Minecraft-faithful normal-detail trees,
 * far-LOD canopy clusters, and landmark structures using O(1) {@code (dx, dz) -> Span[]} lookup.
 */
public final class SeedTreeTemplates
{
	public record Span(int bottomY, int topY, BlockState state) { }

	public static final class Template
	{
		public final int radius;
		public final int size;
		private final Span[][] columns; // indexed by (dz + radius) * size + (dx + radius), ordered top-to-bottom

		Template(int radius, Span[][] columns)
		{
			this.radius = radius;
			this.size = radius * 2 + 1;
			this.columns = columns;
		}

		@Nullable
		public Span[] columnAt(int dx, int dz)
		{
			int ix = dx + radius;
			int iz = dz + radius;
			if (ix < 0 || ix >= size || iz < 0 || iz >= size)
			{
				return null;
			}
			return columns[iz * size + ix];
		}
	}

	/** Far-LOD canopy profile used at detailLevel 3–4 (8–16 block columns) so distant forests stay lush. */
	public record FarCanopy(BlockState leaves, BlockState log, int minHeight, int maxHeight, int coveragePercent) { }

	// ==================== Normal-Detail Tree Models (detailLevel 0..2) ====================

	public static final Template[] OAK = {
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 4, 2, 3, 1),
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 5, 2, 3, 2),
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 6, 3, 3, 3),
		buildFancyOakTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 7, 4),
		buildFancyOakTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 8, 5)
	};

	public static final Template[] SWAMP_OAK = {
		buildSwampOakTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 5, 101),
		buildSwampOakTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 6, 102)
	};

	public static final Template[] BIRCH = {
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 5, 2, 3, 11),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 6, 2, 3, 12),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 7, 2, 3, 13),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 9, 2, 4, 14)
	};

	public static final Template[] TALL_BIRCH = {
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 8, 2, 3, 15),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 10, 2, 4, 16),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 11, 3, 4, 17)
	};

	public static final Template[] SPRUCE = {
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 7, 2, false, 21),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 9, 3, false, 22),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 11, 3, false, 23),
		buildMegaSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 16, 24)
	};

	public static final Template[] SNOWY_SPRUCE = {
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 8, 2, true, 25),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 10, 3, true, 26),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 12, 3, true, 27)
	};

	public static final Template[] MEGA_SPRUCE = {
		buildMegaSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 15, 28),
		buildMegaSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 18, 29),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 10, 3, false, 30)
	};

	public static final Template[] DARK_OAK = {
		buildDarkOakTree(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 6, 3, 31),
		buildDarkOakTree(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 7, 4, 32),
		buildDarkOakTree(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 8, 4, 33)
	};

	public static final Template[] JUNGLE = {
		buildRoundedTree(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 8, 3, 3, 41),
		buildRoundedTree(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 11, 3, 4, 42),
		buildMegaJungleTree(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 17, 43),
		buildJungleBush(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState())
	};

	public static final Template[] CHERRY = {
		buildCherryTree(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 5, 51),
		buildCherryTree(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 6, 52),
		buildCherryTree(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 7, 53)
	};

	public static final Template[] ACACIA = {
		buildAcaciaTree(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 5, false, 61),
		buildAcaciaTree(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 6, true, 62),
		buildAcaciaTree(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 7, true, 63)
	};

	public static final Template[] MANGROVE = {
		buildMangroveTree(Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_ROOTS.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState(), 7, 71),
		buildMangroveTree(Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_ROOTS.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState(), 8, 72)
	};

	public static final Template[] GIANT_MUSHROOM = {
		buildGiantMushroom(Blocks.RED_MUSHROOM_BLOCK.defaultBlockState(), 5, 2, true),
		buildGiantMushroom(Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState(), 6, 3, false)
	};

	// ==================== Far-LOD Canopy Profiles (detailLevel 3..4) ====================

	public static final FarCanopy FAR_OAK = new FarCanopy(Blocks.OAK_LEAVES.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(), 5, 8, 65);
	public static final FarCanopy FAR_SPARSE_OAK = new FarCanopy(Blocks.OAK_LEAVES.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(), 4, 6, 18);
	public static final FarCanopy FAR_BIRCH = new FarCanopy(Blocks.BIRCH_LEAVES.defaultBlockState(), Blocks.BIRCH_LOG.defaultBlockState(), 6, 9, 65);
	public static final FarCanopy FAR_SPRUCE = new FarCanopy(Blocks.SPRUCE_LEAVES.defaultBlockState(), Blocks.SPRUCE_LOG.defaultBlockState(), 7, 13, 70);
	public static final FarCanopy FAR_MEGA_SPRUCE = new FarCanopy(Blocks.SPRUCE_LEAVES.defaultBlockState(), Blocks.SPRUCE_LOG.defaultBlockState(), 10, 17, 75);
	public static final FarCanopy FAR_DARK_OAK = new FarCanopy(Blocks.DARK_OAK_LEAVES.defaultBlockState(), Blocks.DARK_OAK_LOG.defaultBlockState(), 7, 10, 88);
	public static final FarCanopy FAR_JUNGLE = new FarCanopy(Blocks.JUNGLE_LEAVES.defaultBlockState(), Blocks.JUNGLE_LOG.defaultBlockState(), 9, 18, 82);
	public static final FarCanopy FAR_CHERRY = new FarCanopy(Blocks.CHERRY_LEAVES.defaultBlockState(), Blocks.CHERRY_LOG.defaultBlockState(), 5, 8, 45);
	public static final FarCanopy FAR_ACACIA = new FarCanopy(Blocks.ACACIA_LEAVES.defaultBlockState(), Blocks.ACACIA_LOG.defaultBlockState(), 5, 7, 32);
	public static final FarCanopy FAR_MANGROVE = new FarCanopy(Blocks.MANGROVE_LEAVES.defaultBlockState(), Blocks.MANGROVE_LOG.defaultBlockState(), 6, 9, 75);
	public static final FarCanopy FAR_SWAMP = new FarCanopy(Blocks.OAK_LEAVES.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(), 5, 7, 45);

	// ==================== Landmark Structures ====================

	public static final Template DESERT_PYRAMID = buildDesertPyramid();
	public static final Template IGLOO = buildIgloo();
	public static final Template VILLAGE_HOUSE = buildVillageHouse();

	private SeedTreeTemplates() { }

	private static Template buildRoundedTree(BlockState log, BlockState leaves, int trunkH, int crownR, int crownH, int variant)
	{
		int size = crownR * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -crownR; dz <= crownR; dz++)
		{
			for (int dx = -crownR; dx <= crownR; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				boolean isCorner = Math.abs(dx) == crownR && Math.abs(dz) == crownR;
				List<Span> spans = new ArrayList<>(2);

				int leafBot = trunkH - 1;
				int leafTop = leafBot;
				if (dist2 <= crownR * crownR && (!isCorner || ((dx * 3 + dz * 5 + variant) & 1) == 0))
				{
					int taper = (dist2 <= 1) ? crownH : Math.max(1, crownH - 1);
					if (isCorner) taper = Math.max(1, taper - 1);
					leafTop = leafBot + taper;
				}

				if (leafTop > leafBot)
				{
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx == 0 && dz == 0)
				{
					int logTop = Math.min(trunkH, leafBot > 0 ? leafBot : trunkH);
					if (logTop > 0)
					{
						spans.add(new Span(0, logTop, log));
					}
				}
				if (!spans.isEmpty())
				{
					cols[(dz + crownR) * size + (dx + crownR)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(crownR, cols);
	}

	private static Template buildFancyOakTree(BlockState log, BlockState leaves, int trunkH, int variant)
	{
		int r = 4;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= 13)
				{
					int lobeOffset = (((dx + variant) ^ (dz * 3)) & 1);
					int leafBot = Math.max(3, trunkH - 3 + (dist2 > 8 ? 1 : 0));
					int leafTop = trunkH + (dist2 <= 2 ? 4 : (dist2 <= 6 ? 3 : 2)) + (dist2 <= 5 ? lobeOffset : 0);
					if (leafTop > leafBot)
					{
						spans.add(new Span(leafBot, leafTop, leaves));
					}
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, Math.max(3, trunkH - 2), log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildSwampOakTree(BlockState log, BlockState leaves, int trunkH, int variant)
	{
		int r = 3;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= 10)
				{
					boolean droop = dist2 >= 5 && (((dx * 5 + dz * 7 + variant) & 1) == 0);
					int leafBot = droop ? Math.max(2, trunkH - 2) : trunkH - 1;
					int leafTop = trunkH + (dist2 <= 2 ? 3 : 2);
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, trunkH - 1, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildSpruceTree(BlockState log, BlockState leaves, int totalH, int baseR, boolean snowy, int variant)
	{
		int size = baseR * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int trunkStart = 2 + (variant & 1);
		BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();
		for (int dz = -baseR; dz <= baseR; dz++)
		{
			for (int dx = -baseR; dx <= baseR; dx++)
			{
				int manhattan = Math.abs(dx) + Math.abs(dz);
				List<Span> spans = new ArrayList<>(3);

				if (manhattan <= baseR + 1)
				{
					int leafTop = totalH - manhattan * 2;
					if (dx == 0 && dz == 0) leafTop = totalH + 1;
					int leafBot = trunkStart + (manhattan > baseR ? 1 : 0);
					if (leafTop > leafBot)
					{
						if (snowy && manhattan <= 2)
						{
							spans.add(new Span(leafTop, leafTop + 1, snow));
						}
						spans.add(new Span(leafBot, leafTop, leaves));
					}
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, trunkStart, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + baseR) * size + (dx + baseR)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(baseR, cols);
	}

	private static Template buildMegaSpruceTree(BlockState log, BlockState leaves, int totalH, int variant)
	{
		int r = 4;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int leafStart = 4 + (variant & 1);
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				// Centered around 2x2 trunk at (0..1, 0..1)
				double cx = dx - 0.5;
				double cz = dz - 0.5;
				double dist = Math.sqrt(cx * cx + cz * cz);
				List<Span> spans = new ArrayList<>(2);
				if (dist <= 3.6)
				{
					int leafTop = totalH - (int) Math.floor(dist * 2.7);
					int leafBot = leafStart + (dist > 2.5 ? 2 : 0);
					if (leafTop > leafBot)
					{
						spans.add(new Span(leafBot, leafTop, leaves));
					}
				}
				if (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1)
				{
					spans.add(new Span(0, leafStart, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildDarkOakTree(BlockState log, BlockState leaves, int trunkH, int r, int variant)
	{
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int maxD2 = r * r + 1;
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= maxD2)
				{
					int leafBot = trunkH - 1;
					int leafTop = leafBot + (dist2 <= 4 ? 4 : (dist2 <= 9 ? 3 : 2));
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1)
				{
					spans.add(new Span(0, trunkH - 1, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildMegaJungleTree(BlockState log, BlockState leaves, int trunkH, int variant)
	{
		int r = 4;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				double cx = dx - 0.5;
				double cz = dz - 0.5;
				double dist2 = cx * cx + cz * cz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= 16.5)
				{
					int leafBot = trunkH - 1;
					int leafTop = trunkH + (dist2 <= 4.5 ? 4 : (dist2 <= 10.0 ? 3 : 2));
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1)
				{
					spans.add(new Span(0, trunkH - 1, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildJungleBush(BlockState log, BlockState leaves)
	{
		int r = 2;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				if (dist2 <= 5)
				{
					int top = (dist2 <= 1) ? 3 : 2;
					cols[(dz + r) * size + (dx + r)] = new Span[]{ new Span(0, top, leaves) };
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildCherryTree(BlockState log, BlockState leaves, int trunkH, int variant)
	{
		int r = 4;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int ox = (variant & 1) == 0 ? 1 : -1;
		int oz = ((variant >> 1) & 1) == 0 ? 1 : -1;
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int d1 = (dx - ox) * (dx - ox) + dz * dz;
				int d2 = (dx + ox) * (dx + ox) + (dz - oz) * (dz - oz);
				List<Span> spans = new ArrayList<>(2);
				if (d1 <= 8 || d2 <= 6)
				{
					int leafBot = trunkH - 1;
					int leafTop = trunkH + ((d1 <= 2 || d2 <= 2) ? 3 : 2);
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, trunkH - 1, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildAcaciaTree(BlockState log, BlockState leaves, int trunkH, boolean forked, int variant)
	{
		int r = 4;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int ox = (variant & 1) == 0 ? 1 : -1;
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int d1 = (dx - ox) * (dx - ox) + dz * dz;
				int d2 = (dx + ox * 2) * (dx + ox * 2) + (dz - 1) * (dz - 1);
				List<Span> spans = new ArrayList<>(2);
				if (d1 <= 7)
				{
					spans.add(new Span(trunkH, trunkH + (d1 <= 2 ? 2 : 1), leaves));
				}
				else if (forked && d2 <= 5)
				{
					spans.add(new Span(trunkH - 1, trunkH + 1, leaves));
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, trunkH, log));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildMangroveTree(BlockState log, BlockState roots, BlockState leaves, int trunkH, int variant)
	{
		int r = 3;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= 10)
				{
					int leafBot = trunkH - 2;
					int leafTop = trunkH + (dist2 <= 3 ? 3 : 2);
					spans.add(new Span(leafBot, leafTop, leaves));
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(2, trunkH - 2, log));
				}
				else if (Math.abs(dx) + Math.abs(dz) == 1)
				{
					spans.add(new Span(0, 3, roots));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildGiantMushroom(BlockState cap, int stemH, int r, boolean dome)
	{
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		BlockState stem = Blocks.MUSHROOM_STEM.defaultBlockState();
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= r * r + 1)
				{
					int capBot = dome ? (dist2 <= 1 ? stemH : stemH - 2) : stemH;
					int capTop = dome ? (dist2 <= 1 ? stemH + 2 : stemH + 1) : stemH + 1;
					spans.add(new Span(capBot, capTop, cap));
				}
				if (dx == 0 && dz == 0)
				{
					spans.add(new Span(0, stemH, stem));
				}
				if (!spans.isEmpty())
				{
					cols[(dz + r) * size + (dx + r)] = spans.toArray(new Span[0]);
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildDesertPyramid()
	{
		int r = 9;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		BlockState sandstone = Blocks.SANDSTONE.defaultBlockState();
		BlockState orange = Blocks.ORANGE_TERRACOTTA.defaultBlockState();
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int m = Math.max(Math.abs(dx), Math.abs(dz));
				int h = Math.max(1, 10 - m);
				if (dz >= 5 && dz <= 8 && (Math.abs(dx) >= 6 && Math.abs(dx) <= 9))
				{
					cols[(dz + r) * size + (dx + r)] = new Span[]{
						new Span(8, 10, orange),
						new Span(0, 8, sandstone)
					};
				}
				else
				{
					cols[(dz + r) * size + (dx + r)] = new Span[]{ new Span(0, h, sandstone) };
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildIgloo()
	{
		int r = 3;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int dist2 = dx * dx + dz * dz;
				if (dist2 <= 10)
				{
					int h = (dist2 <= 2) ? 4 : (dist2 <= 5 ? 3 : 2);
					cols[(dz + r) * size + (dx + r)] = new Span[]{ new Span(0, h, snow) };
				}
			}
		}
		return new Template(r, cols);
	}

	private static Template buildVillageHouse()
	{
		int r = 3;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
		BlockState planks = Blocks.OAK_PLANKS.defaultBlockState();
		BlockState roof = Blocks.OAK_STAIRS.defaultBlockState();
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int roofH = 4 + Math.max(0, 3 - Math.abs(dx));
				cols[(dz + r) * size + (dx + r)] = new Span[]{
					new Span(4, roofH, roof),
					new Span(2, 4, planks),
					new Span(0, 2, cobble)
				};
			}
		}
		return new Template(r, cols);
	}
}
