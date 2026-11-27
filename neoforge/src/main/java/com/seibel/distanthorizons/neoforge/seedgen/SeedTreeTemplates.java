package com.seibel.distanthorizons.neoforge.seedgen;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Pre-compiled 3D voxel column templates for Minecraft-faithful trees and landmark structures,
 * using SeedGen's {@code (dx, dz) -> Span[]} vertical column-table architecture for O(1) lookup.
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

	public static final Template[] OAK = {
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 4, 2, 2, 1),
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 5, 2, 3, 2),
		buildRoundedTree(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), 6, 3, 3, 3)
	};

	public static final Template[] BIRCH = {
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 5, 2, 2, 11),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 6, 2, 2, 12),
		buildRoundedTree(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(), 7, 2, 3, 13)
	};

	public static final Template[] SPRUCE = {
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 7, 2, 21),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 9, 3, 22),
		buildSpruceTree(Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(), 11, 3, 23)
	};

	public static final Template[] DARK_OAK = {
		buildDarkOakTree(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 6, 31),
		buildDarkOakTree(Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(), 7, 32)
	};

	public static final Template[] JUNGLE = {
		buildRoundedTree(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 8, 3, 3, 41),
		buildRoundedTree(Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(), 11, 3, 4, 42)
	};

	public static final Template[] CHERRY = {
		buildRoundedTree(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 5, 3, 3, 51),
		buildRoundedTree(Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(), 6, 3, 3, 52)
	};

	public static final Template[] ACACIA = {
		buildAcaciaTree(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 5, 61),
		buildAcaciaTree(Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(), 6, 62)
	};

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

	private static Template buildSpruceTree(BlockState log, BlockState leaves, int totalH, int baseR, int variant)
	{
		int size = baseR * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int trunkStart = 2 + (variant & 1);
		for (int dz = -baseR; dz <= baseR; dz++)
		{
			for (int dx = -baseR; dx <= baseR; dx++)
			{
				int manhattan = Math.abs(dx) + Math.abs(dz);
				List<Span> spans = new ArrayList<>(2);

				if (manhattan <= baseR + 1)
				{
					// Conical spruce spire profile
					int leafTop = totalH - manhattan * 2;
					if (dx == 0 && dz == 0) leafTop = totalH + 1;
					int leafBot = trunkStart + (manhattan > baseR ? 1 : 0);
					if (leafTop > leafBot)
					{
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

	private static Template buildDarkOakTree(BlockState log, BlockState leaves, int trunkH, int variant)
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
					int leafBot = trunkH - 1;
					int leafTop = leafBot + (dist2 <= 4 ? 3 : 2);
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

	private static Template buildAcaciaTree(BlockState log, BlockState leaves, int trunkH, int variant)
	{
		int r = 3;
		int size = r * 2 + 1;
		Span[][] cols = new Span[size * size][];
		int ox = (variant & 1) == 0 ? 1 : -1;
		for (int dz = -r; dz <= r; dz++)
		{
			for (int dx = -r; dx <= r; dx++)
			{
				int ddx = dx - ox;
				int dist2 = ddx * ddx + dz * dz;
				List<Span> spans = new ArrayList<>(2);
				if (dist2 <= 7)
				{
					int leafBot = trunkH;
					int leafTop = trunkH + (dist2 <= 2 ? 2 : 1);
					spans.add(new Span(leafBot, leafTop, leaves));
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
				// Two front towers
				if (dz >= 5 && dz <= 8 && (Math.abs(dx) >= 6 && Math.abs(dx) <= 9))
				{
					h = 10;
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
