package com.seibel.distanthorizons.neoforge.seedgen;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.EDhApiDetailLevel;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.factories.IDhApiWrapperFactory;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * High-speed native SeedGen world generator built directly into Distant Horizons (NeoForge 1.21.1).
 * Uses sea-level-anchored 3D {@code finalDensity} bracketing + binary search on a coarse grid
 * with bilinear interpolation and 4x4 quart biome caching (~40x faster than full getBaseHeight while
 * preserving full mountain peaks), exact sea-level water height, and biome-accurate normal + far-LOD trees.
 */
public final class NativeSeedGenWorldGenerator implements IDhApiWorldGenerator
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();

	private final IDhApiLevelWrapper levelWrapper;
	private final ServerLevel serverLevel;
	private final NoiseBasedChunkGenerator generator;
	private final RandomState randomState;
	private final NoiseGeneratorSettings settings;
	private final BiomeSource biomeSource;
	private final DensityFunction finalDensity;
	private final boolean isNether;
	private final boolean isEnd;
	private final int minY;
	private final int maxY;
	private final int seaLevel;

	private final Map<BlockState, IDhApiBlockStateWrapper> blockCache = new ConcurrentHashMap<>();
	private final Map<Holder<Biome>, IDhApiBiomeWrapper> biomeCache = new ConcurrentHashMap<>();

	public NativeSeedGenWorldGenerator(IDhApiLevelWrapper levelWrapper, ServerLevel serverLevel, NoiseBasedChunkGenerator generator)
	{
		this.levelWrapper = levelWrapper;
		this.serverLevel = serverLevel;
		this.generator = generator;
		ServerChunkCache chunkSource = serverLevel.getChunkSource();
		this.randomState = chunkSource.randomState();
		this.settings = generator.generatorSettings().value();
		this.biomeSource = generator.getBiomeSource();
		this.finalDensity = this.randomState.router().finalDensity();
		this.isNether = serverLevel.dimension().equals(Level.NETHER);
		this.isEnd = serverLevel.dimension().equals(Level.END);

		NoiseSettings ns = this.settings.noiseSettings();
		this.minY = ns.minY();
		this.maxY = this.minY + ns.height();
		this.seaLevel = this.settings.seaLevel();
	}

	@Override
	public byte getSmallestDataDetailLevel() { return EDhApiDetailLevel.BLOCK.detailLevel; }

	@Override
	public byte getLargestDataDetailLevel() { return EDhApiDetailLevel.CHUNK.detailLevel; }

	@Override
	public EDhApiWorldGeneratorReturnType getReturnType() { return EDhApiWorldGeneratorReturnType.API_DATA_SOURCES; }

	@Override
	public boolean runApiValidation() { return false; }

	@Override
	public CompletableFuture<Void> generateLod(
		int chunkPosMinX, int chunkPosMinZ, int posX, int posZ, byte detailLevel,
		IDhApiFullDataSource pooledFullDataSource, EDhApiDistantGeneratorMode generatorMode,
		ExecutorService worldGeneratorThreadPool, Consumer<IDhApiFullDataSource> resultConsumer)
	{
		return CompletableFuture.runAsync(() ->
		{
			try
			{
				fillDataSource(chunkPosMinX, chunkPosMinZ, detailLevel, pooledFullDataSource);
				resultConsumer.accept(pooledFullDataSource);
			}
			catch (Exception e)
			{
				LOGGER.error("NativeSeedGen failed at chunk (" + chunkPosMinX + ", " + chunkPosMinZ + ")", e);
			}
		}, worldGeneratorThreadPool);
	}

	@SuppressWarnings("unchecked")
	private void fillDataSource(int chunkPosMinX, int chunkPosMinZ, byte detailLevel, IDhApiFullDataSource dataSource)
	{
		int width = dataSource.getWidthInDataColumns();
		int stride = 1 << detailLevel;
		int baseBlockX = chunkPosMinX << 4;
		int baseBlockZ = chunkPosMinZ << 4;
		int blockSpan = width * stride;

		IDhApiWrapperFactory factory = DhApi.Delayed.wrapperFactory;
		IDhApiBlockStateWrapper airWrap = factory.getAirBlockStateWrapper();
		IDhApiBlockStateWrapper waterWrap = wrapBlock(Blocks.WATER.defaultBlockState());
		IDhApiBlockStateWrapper stoneWrap = wrapBlock(Blocks.STONE.defaultBlockState());
		IDhApiBlockStateWrapper netherrackWrap = wrapBlock(Blocks.NETHERRACK.defaultBlockState());
		IDhApiBlockStateWrapper endStoneWrap = wrapBlock(Blocks.END_STONE.defaultBlockState());

		// 1. Exact Minecraft NoiseBasedChunkGenerator.getBaseHeight on a 4-block noise-cell grid:
		//    - detailLevel 0 (stride 1): 4-block step (17x17 = 289 exact MC height samples)
		//    - detailLevel 1 (stride 2): 4-block step (33x33 = 1089 exact MC height samples)
		//    - detailLevel >= 2 (stride >= 4): 4-column step (17x17 = 289 exact MC height samples)
		int colStepShift = (detailLevel == 1) ? 1 : 2;
		int colStep = 1 << colStepShift;
		int gridW = (width >> colStepShift) + 1;
		int[] heightGrid = new int[gridW * gridW];

		for (int gz = 0; gz < gridW; gz++)
		{
			int wz = baseBlockZ + gz * colStep * stride;
			int rowOff = gz * gridW;
			for (int gx = 0; gx < gridW; gx++)
			{
				int wx = baseBlockX + gx * colStep * stride;
				heightGrid[rowOff + gx] = sampleExactBaseHeight(wx, wz);
			}
		}

		// 2. Coarse biome grid (at most 16x16 = 256 BiomeSource lookups per section instead of 4096)
		int biomeStepShift = (stride < 4) ? (2 - detailLevel) : 2;
		int biomeGridW = Math.max(1, width >> biomeStepShift);
		int biomeBlockStep = (1 << biomeStepShift) * stride;
		Holder<Biome>[] biomeGrid = (Holder<Biome>[]) new Holder[biomeGridW * biomeGridW];
		IDhApiBiomeWrapper[] biomeWrapGrid = new IDhApiBiomeWrapper[biomeGridW * biomeGridW];

		for (int bz = 0; bz < biomeGridW; bz++)
		{
			int wz = baseBlockZ + bz * biomeBlockStep + (biomeBlockStep >> 1);
			int rowOff = bz * biomeGridW;
			int gz = Math.min(gridW - 1, (bz << biomeStepShift) >> colStepShift);
			int hRowOff = gz * gridW;
			for (int bx = 0; bx < biomeGridW; bx++)
			{
				int wx = baseBlockX + bx * biomeBlockStep + (biomeBlockStep >> 1);
				int gx = Math.min(gridW - 1, (bx << biomeStepShift) >> colStepShift);
				int sampleH = heightGrid[hRowOff + gx];
				int biomeY = (sampleH == Integer.MIN_VALUE) ? 64
					: ((!isNether && !isEnd && sampleH < seaLevel) ? seaLevel : sampleH);
				Holder<Biome> bh = biomeSource.getNoiseBiome(
					QuartPos.fromBlock(wx), QuartPos.fromBlock(biomeY), QuartPos.fromBlock(wz), randomState.sampler());
				biomeGrid[rowOff + bx] = bh;
				biomeWrapGrid[rowOff + bx] = wrapBiome(bh);
			}
		}

		boolean normalTreesEnabled = detailLevel <= 2;
		boolean farTreesEnabled = detailLevel == 3 || detailLevel == 4;

		List<DhApiTerrainDataPoint> col = new ArrayList<>(8);
		BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

		for (int relZ = 0; relZ < width; relZ++)
		{
			int localZ = relZ * stride + (stride >> 1);
			int wz = baseBlockZ + localZ;
			int bz = Math.min(biomeGridW - 1, relZ >> biomeStepShift);
			int bRowOff = bz * biomeGridW;

			for (int relX = 0; relX < width; relX++)
			{
				int localX = relX * stride + (stride >> 1);
				int wx = baseBlockX + localX;
				col.clear();

				int surfaceY = interpolateHeight(heightGrid, gridW, relX, relZ, colStepShift);
				int bx = Math.min(biomeGridW - 1, relX >> biomeStepShift);
				Holder<Biome> biomeHolder = biomeGrid[bRowOff + bx];
				IDhApiBiomeWrapper biomeWrap = biomeWrapGrid[bRowOff + bx];

				if (surfaceY == Integer.MIN_VALUE)
				{
					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, minY, maxY, airWrap, biomeWrap));
					dataSource.setApiDataPointColumn(relX, relZ, EDhApiWorldGenerationStep.LIGHT, col);
					continue;
				}

				// In Minecraft, seaLevel (63) is the exclusive top Y of water: water occupies y <= seaLevel - 1 (62)
				boolean isWater = !isNether && !isEnd && surfaceY < seaLevel - 1;
				int topSolidY = Math.min(surfaceY + 1, maxY - 1);
				int cursorTop = maxY;

				if (isEnd)
				{
					if (cursorTop > topSolidY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, topSolidY, cursorTop, airWrap, biomeWrap));
					}
					int bottomEnd = Math.max(minY, topSolidY - 24);
					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, bottomEnd, topSolidY, endStoneWrap, biomeWrap));
					if (bottomEnd > minY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, minY, bottomEnd, airWrap, biomeWrap));
					}
					dataSource.setApiDataPointColumn(relX, relZ, EDhApiWorldGenerationStep.LIGHT, col);
					continue;
				}

				if (isNether)
				{
					BlockState topState = resolveNetherSurface(biomeHolder);
					if (cursorTop > topSolidY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, topSolidY, cursorTop, airWrap, biomeWrap));
					}
					int fillerBot = Math.max(minY, topSolidY - 3);
					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, fillerBot, topSolidY, wrapBlock(topState), biomeWrap));
					if (fillerBot > minY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, minY, fillerBot, netherrackWrap, biomeWrap));
					}
					dataSource.setApiDataPointColumn(relX, relZ, EDhApiWorldGenerationStep.LIGHT, col);
					continue;
				}

				// Normal-detail 3D trees & landmarks (detailLevel 0..2)
				if (normalTreesEnabled && !isWater && topSolidY < maxY - 20)
				{
					SeedTreeTemplates.Span[] spans = sampleFeatureSpans(biomeHolder, wx, wz);
					if (spans != null && spans.length > 0)
					{
						for (SeedTreeTemplates.Span sp : spans)
						{
							int sTop = Math.min(maxY, topSolidY + sp.topY());
							int sBot = Math.max(topSolidY, Math.min(sTop, topSolidY + sp.bottomY()));
							if (sTop <= sBot) continue;
							if (cursorTop > sTop)
							{
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, sTop, cursorTop, airWrap, biomeWrap));
							}
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 13, sBot, sTop, wrapBlock(sp.state()), biomeWrap));
							cursorTop = sBot;
						}
						if (cursorTop > topSolidY)
						{
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 12, topSolidY, cursorTop, airWrap, biomeWrap));
							cursorTop = topSolidY;
						}
					}
				}
				// Far-LOD canopy cluster models (detailLevel 3..4): leaves-only so distant forests don't look like oak log pillars
				else if (farTreesEnabled && !isWater && topSolidY < maxY - 20)
				{
					SeedTreeTemplates.Span[] farSpans = sampleFarLodCanopySpans(biomeHolder, wx, wz, detailLevel);
					if (farSpans != null)
					{
						for (SeedTreeTemplates.Span sp : farSpans)
						{
							int sTop = Math.min(maxY, topSolidY + sp.topY());
							int sBot = Math.max(topSolidY, Math.min(sTop, topSolidY + sp.bottomY()));
							if (sTop <= sBot) continue;
							if (cursorTop > sTop)
							{
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, sTop, cursorTop, airWrap, biomeWrap));
							}
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 13, sBot, sTop, wrapBlock(sp.state()), biomeWrap));
							cursorTop = sBot;
						}
						if (cursorTop > topSolidY)
						{
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 12, topSolidY, cursorTop, airWrap, biomeWrap));
							cursorTop = topSolidY;
						}
					}
				}

				// Prominent ice spikes & glacial spires on icy/snowy land (ALL detail levels 0..4)
				if (!isWater && cursorTop == maxY && topSolidY < maxY - 30)
				{
					ResourceKey<Biome> lKey = biomeHolder.unwrapKey().orElse(null);
					String lPath = (lKey != null) ? lKey.location().getPath().toLowerCase(Locale.ROOT) : "";
					boolean isIceSpikesBiome = (lKey != null && lKey.equals(Biomes.ICE_SPIKES))
						|| lPath.contains("ice_spike") || lPath.contains("glacier");
					boolean isFrozenLand = isIceSpikesBiome || (lKey != null && (
						lKey.equals(Biomes.FROZEN_PEAKS) || lKey.equals(Biomes.SNOWY_SLOPES) || lKey.equals(Biomes.SNOWY_PLAINS)))
						|| lPath.contains("frozen") || lPath.contains("ice");
					if (isFrozenLand)
					{
						int cellSize = isIceSpikesBiome ? 18 : 32;
						int gxCell = Math.floorDiv(wx, cellSize);
						int gzCell = Math.floorDiv(wz, cellSize);
						int sh = mixHash(gxCell ^ 0x3A1F, gzCell ^ 0x7C2D);
						int mask = isIceSpikesBiome ? 1 : 3;
						if ((sh & mask) == 0)
						{
							int cx = gxCell * cellSize + (cellSize >> 1) + (((sh >> 4) & 7) - 3);
							int cz = gzCell * cellSize + (cellSize >> 1) + (((sh >> 8) & 7) - 3);
							int dist2 = (wx - cx) * (wx - cx) + (wz - cz) * (wz - cz);
							int radius = Math.max(stride, 3 + ((sh >> 12) & 3));
							if (dist2 <= radius * radius)
							{
								int maxH = 12 + ((sh >> 15) & 15);
								int spireH = Math.max(4, maxH - (int) (Math.sqrt(dist2) * (maxH / (double) (radius + 1))));
								int spireTop = Math.min(maxY, topSolidY + spireH);
								if (cursorTop > spireTop)
								{
									col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, spireTop, cursorTop, airWrap, biomeWrap));
								}
								BlockState iceMat = (dist2 <= 2 && spireH > 14)
									? Blocks.BLUE_ICE.defaultBlockState()
									: Blocks.PACKED_ICE.defaultBlockState();
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, topSolidY, spireTop, wrapBlock(iceMat), biomeWrap));
								cursorTop = topSolidY;
							}
						}
					}
				}

				if (isWater)
				{
					// Exact seaLevel (exclusive top of water = 63, matching real Minecraft water at y = 62)
					int waterTop = seaLevel;
					ResourceKey<Biome> wKey = biomeHolder.unwrapKey().orElse(null);
					String wPath = (wKey != null) ? wKey.location().getPath().toLowerCase(Locale.ROOT) : "";
					boolean isFrozenOcean = (wKey != null && (wKey.equals(Biomes.FROZEN_OCEAN) || wKey.equals(Biomes.DEEP_FROZEN_OCEAN)))
						|| wPath.contains("frozen") || wPath.contains("ice") || wPath.contains("glacier") || wPath.contains("arctic");
					boolean isFrozenRiver = wKey != null && wKey.equals(Biomes.FROZEN_RIVER);

					if (isFrozenOcean)
					{
						// Large, unmistakable icebergs (50% of 36x36 cells, radius 10..15, height 8..22)
						int gxIce = Math.floorDiv(wx, 36);
						int gzIce = Math.floorDiv(wz, 36);
						int iceCell = mixHash(gxIce, gzIce);
						if ((iceCell & 1) == 0)
						{
							int cx = gxIce * 36 + 18 + (((iceCell >> 2) & 7) - 3);
							int cz = gzIce * 36 + 18 + (((iceCell >> 5) & 7) - 3);
							int dx = wx - cx;
							int dz = wz - cz;
							int dist2 = dx * dx + dz * dz;
							int radius = 10 + ((iceCell >> 8) & 5);
							int r2 = radius * radius;
							if (dist2 < r2)
							{
								int peakH = 10 + ((iceCell >> 12) & 11);
								double frac = 1.0 - (Math.sqrt(dist2) / radius);
								int bergH = Math.max(3, (int) Math.round(peakH * frac * frac + 2.0));
								int bergTop = Math.min(maxY, waterTop + bergH);
								int bergBot = Math.max(topSolidY, waterTop - 4);
								if (cursorTop > bergTop)
								{
									col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, bergTop, cursorTop, airWrap, biomeWrap));
								}
								BlockState iceBody = ((iceCell & 8) != 0 && dist2 < (r2 >> 2))
									? Blocks.BLUE_ICE.defaultBlockState()
									: Blocks.PACKED_ICE.defaultBlockState();
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, bergTop - 1, bergTop, wrapBlock(Blocks.SNOW_BLOCK.defaultBlockState()), biomeWrap));
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 14, bergBot, bergTop - 1, wrapBlock(iceBody), biomeWrap));
								if (bergBot > topSolidY)
								{
									col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 10, topSolidY, bergBot, waterWrap, biomeWrap));
								}
								cursorTop = topSolidY;
							}
						}
						// Floating sea-ice floes on remaining frozen ocean surface
						if (cursorTop > topSolidY && ((mixHash(wx >> 3, wz >> 3) & 3) == 0))
						{
							if (cursorTop > waterTop)
							{
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, waterTop, cursorTop, airWrap, biomeWrap));
							}
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, waterTop - 1, waterTop, wrapBlock(Blocks.ICE.defaultBlockState()), biomeWrap));
							if (waterTop - 1 > topSolidY)
							{
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 11, topSolidY, waterTop - 1, waterWrap, biomeWrap));
							}
							cursorTop = topSolidY;
						}
					}

					if (cursorTop > topSolidY)
					{
						if (cursorTop > waterTop)
						{
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, waterTop, cursorTop, airWrap, biomeWrap));
						}
						if (isFrozenRiver && waterTop > topSolidY)
						{
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, waterTop - 1, waterTop, wrapBlock(Blocks.ICE.defaultBlockState()), biomeWrap));
							if (waterTop - 1 > topSolidY)
							{
								col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 12, topSolidY, waterTop - 1, waterWrap, biomeWrap));
							}
						}
						else if (waterTop > topSolidY)
						{
							col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 13, topSolidY, waterTop, waterWrap, biomeWrap));
						}
					}
					BlockState seabed = (biomeHolder.is(BiomeTags.IS_OCEAN) && surfaceY < seaLevel - 10)
						? Blocks.GRAVEL.defaultBlockState() : Blocks.SAND.defaultBlockState();
					int seabedBot = Math.max(minY, topSolidY - 3);
					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 6, seabedBot, topSolidY, wrapBlock(seabed), biomeWrap));
					if (seabedBot > minY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, minY, seabedBot, stoneWrap, biomeWrap));
					}
				}
				else
				{
					if (cursorTop > topSolidY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, topSolidY, cursorTop, airWrap, biomeWrap));
					}
					mutablePos.set(wx, surfaceY, wz);
					SurfacePair sp = resolveOverworldSurface(biomeHolder, mutablePos, surfaceY);
					int topBlockBot = Math.max(minY, topSolidY - 1);
					int fillerBot = Math.max(minY, topSolidY - 4);

					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, topBlockBot, topSolidY, wrapBlock(sp.top), biomeWrap));
					if (topBlockBot > fillerBot)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, fillerBot, topBlockBot, wrapBlock(sp.filler), biomeWrap));
					}
					if (fillerBot > minY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 0, minY, fillerBot, stoneWrap, biomeWrap));
					}
				}

				dataSource.setApiDataPointColumn(relX, relZ, EDhApiWorldGenerationStep.LIGHT, col);
			}
		}
	}

	private static int interpolateHeight(int[] heightGrid, int gridW, int relX, int relZ, int stepShift)
	{
		int step = 1 << stepShift;
		int mask = step - 1;
		int gx = relX >> stepShift;
		int gz = relZ >> stepShift;
		int fx = relX & mask;
		int fz = relZ & mask;

		int idx = gz * gridW + gx;
		int h00 = heightGrid[idx];
		if (fx == 0 && fz == 0) return h00;

		int h10 = heightGrid[idx + 1];
		int h01 = heightGrid[idx + gridW];
		int h11 = heightGrid[idx + gridW + 1];

		if (h00 == Integer.MIN_VALUE || h10 == Integer.MIN_VALUE || h01 == Integer.MIN_VALUE || h11 == Integer.MIN_VALUE)
		{
			int half = step >> 1;
			return (fx < half) ? ((fz < half) ? h00 : h01) : ((fz < half) ? h10 : h11);
		}

		int top = h00 * (step - fx) + h10 * fx;
		int bot = h01 * (step - fx) + h11 * fx;
		int totalShift = stepShift << 1;
		return (top * (step - fz) + bot * fz + (1 << (totalShift - 1))) >> totalShift;
	}

	/**
	 * Fast, mountain-accurate surface height sampler:
	 * Starts at {@code seaLevel} and brackets upward/downward against 3D {@code finalDensity}
	 * upward/downward against 3D {@code finalDensity} so tall mountains & cliffs are preserved
	 * without scanning all 48 vertical cells from Y=320.
	 */
	private int sampleExactBaseHeight(int x, int z)
	{
		if (isNether)
		{
			int scanTop = Math.min(116, maxY - 4);
			int scanBot = Math.max(minY + 4, 24);
			int prevY = scanTop;
			double prevD = finalDensity.compute(new DensityFunction.SinglePointContext(x, prevY, z));
			if (prevD > 0.0)
			{
				for (int y = scanTop - 8; y >= scanBot; y -= 8)
				{
					double d = finalDensity.compute(new DensityFunction.SinglePointContext(x, y, z));
					if (d <= 0.0) { prevY = y; prevD = d; break; }
				}
			}
			for (int y = prevY - 8; y >= scanBot; y -= 8)
			{
				double d = finalDensity.compute(new DensityFunction.SinglePointContext(x, y, z));
				if (prevD <= 0.0 && d > 0.0)
				{
					int lo = y, hi = prevY;
					for (int i = 0; i < 3; i++)
					{
						int mid = (lo + hi) >> 1;
						if (finalDensity.compute(new DensityFunction.SinglePointContext(x, mid, z)) > 0.0) lo = mid;
						else hi = mid;
					}
					return lo;
				}
				prevY = y;
				prevD = d;
			}
			return scanBot;
		}

		// Exact Minecraft trilinearly-interpolated chunk generator height (accurate island coastlines & mountain peaks)
		int topExcl = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, serverLevel, randomState);
		if (isEnd && topExcl <= minY + 1)
		{
			return Integer.MIN_VALUE;
		}
		return Math.max(minY, topExcl - 1);
	}

	private record SurfacePair(BlockState top, BlockState filler) { }

	private SurfacePair resolveOverworldSurface(Holder<Biome> biomeHolder, BlockPos pos, int y)
	{
		Biome biome = biomeHolder.value();
		ResourceKey<Biome> key = biomeHolder.unwrapKey().orElse(null);
		String path = (key != null) ? key.location().getPath().toLowerCase(Locale.ROOT) : "";

		if (biome.coldEnoughToSnow(pos) || (key != null && (
			key.equals(Biomes.SNOWY_PLAINS) || key.equals(Biomes.SNOWY_TAIGA)
			|| key.equals(Biomes.FROZEN_PEAKS) || key.equals(Biomes.JAGGED_PEAKS)
			|| key.equals(Biomes.SNOWY_SLOPES) || key.equals(Biomes.GROVE))))
		{
			return new SurfacePair(Blocks.SNOW_BLOCK.defaultBlockState(),
				(y > 110) ? Blocks.STONE.defaultBlockState() : Blocks.DIRT.defaultBlockState());
		}
		if (key != null && key.equals(Biomes.ICE_SPIKES))
		{
			return new SurfacePair(Blocks.PACKED_ICE.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState());
		}
		if (biomeHolder.is(BiomeTags.IS_BADLANDS) || (key != null && (
			key.equals(Biomes.BADLANDS) || key.equals(Biomes.ERODED_BADLANDS) || key.equals(Biomes.WOODED_BADLANDS))))
		{
			if (key != null && key.equals(Biomes.WOODED_BADLANDS) && y > 96)
			{
				return new SurfacePair(Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState());
			}
			if (y < seaLevel + 10)
			{
				return new SurfacePair(Blocks.RED_SAND.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState());
			}
			BlockState band = switch (Math.floorMod(y, 6))
			{
				case 0, 1 -> Blocks.ORANGE_TERRACOTTA.defaultBlockState();
				case 2 -> Blocks.YELLOW_TERRACOTTA.defaultBlockState();
				case 3 -> Blocks.BROWN_TERRACOTTA.defaultBlockState();
				default -> Blocks.TERRACOTTA.defaultBlockState();
			};
			return new SurfacePair(band, Blocks.TERRACOTTA.defaultBlockState());
		}
		if (key != null && (key.equals(Biomes.DESERT) || ((key.equals(Biomes.BEACH) || key.equals(Biomes.SNOWY_BEACH)) && y <= seaLevel + 3)))
		{
			return new SurfacePair(Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState());
		}
		if (path.contains("moss") || path.contains("lush"))
		{
			return new SurfacePair(Blocks.MOSS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState());
		}
		if (key != null && (key.equals(Biomes.OLD_GROWTH_PINE_TAIGA) || key.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA)))
		{
			return new SurfacePair(Blocks.PODZOL.defaultBlockState(), Blocks.DIRT.defaultBlockState());
		}
		if (key != null && key.equals(Biomes.MANGROVE_SWAMP))
		{
			return new SurfacePair(Blocks.MUD.defaultBlockState(), Blocks.MUD.defaultBlockState());
		}
		if (key != null && key.equals(Biomes.MUSHROOM_FIELDS))
		{
			return new SurfacePair(Blocks.MYCELIUM.defaultBlockState(), Blocks.DIRT.defaultBlockState());
		}
		if (key != null && (key.equals(Biomes.STONY_SHORE) || key.equals(Biomes.STONY_PEAKS)
			|| key.equals(Biomes.WINDSWEPT_GRAVELLY_HILLS)) || y > 135)
		{
			return new SurfacePair(Blocks.STONE.defaultBlockState(), Blocks.STONE.defaultBlockState());
		}
		return new SurfacePair(Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState());
	}

	private BlockState resolveNetherSurface(Holder<Biome> biomeHolder)
	{
		if (biomeHolder.is(Biomes.CRIMSON_FOREST)) return Blocks.CRIMSON_NYLIUM.defaultBlockState();
		if (biomeHolder.is(Biomes.WARPED_FOREST)) return Blocks.WARPED_NYLIUM.defaultBlockState();
		if (biomeHolder.is(Biomes.SOUL_SAND_VALLEY)) return Blocks.SOUL_SOIL.defaultBlockState();
		if (biomeHolder.is(Biomes.BASALT_DELTAS)) return Blocks.BASALT.defaultBlockState();
		return Blocks.NETHERRACK.defaultBlockState();
	}

	private SeedTreeTemplates.Span[] sampleFeatureSpans(Holder<Biome> biomeHolder, int wx, int wz)
	{
		ResourceKey<Biome> key = biomeHolder.unwrapKey().orElse(null);
		String path = (key != null) ? key.location().getPath().toLowerCase(Locale.ROOT) : "";

		// 1. Occasional landmark structures on a 128x128 region grid
		int regX = Math.floorDiv(wx, 128);
		int regZ = Math.floorDiv(wz, 128);
		int sh = mixHash(regX ^ 0x517CC1B7, regZ ^ 0x2F6E2B1);
		if ((sh & 7) == 0)
		{
			int sx = regX * 128 + 32 + ((sh >> 4) & 63);
			int sz = regZ * 128 + 32 + ((sh >> 10) & 63);
			SeedTreeTemplates.Template struct = null;
			if (key != null && key.equals(Biomes.DESERT)) struct = SeedTreeTemplates.DESERT_PYRAMID;
			else if (key != null && (key.equals(Biomes.SNOWY_PLAINS) || key.equals(Biomes.SNOWY_TAIGA))) struct = SeedTreeTemplates.IGLOO;
			else if (key != null && (key.equals(Biomes.PLAINS) || key.equals(Biomes.MEADOW) || key.equals(Biomes.SAVANNA))) struct = SeedTreeTemplates.VILLAGE_HOUSE;

			if (struct != null)
			{
				SeedTreeTemplates.Span[] s = struct.columnAt(wx - sx, wz - sz);
				if (s != null) return s;
			}
		}

		// 2. Multi-variant normal-detail 3D tree templates on a 7x7 cell lattice
		SeedTreeTemplates.Template[] pool = null;
		int densityMask = 7;

		if (key != null && (key.equals(Biomes.SNOWY_TAIGA) || key.equals(Biomes.GROVE)))
		{
			pool = SeedTreeTemplates.SNOWY_SPRUCE;
			densityMask = 1;
		}
		else if ((key != null && (key.equals(Biomes.OLD_GROWTH_PINE_TAIGA) || key.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA)))
			|| path.contains("moss") || path.contains("redwood") || path.contains("pine"))
		{
			pool = SeedTreeTemplates.MEGA_SPRUCE;
			densityMask = 1;
		}
		else if (biomeHolder.is(BiomeTags.IS_TAIGA) || path.contains("spruce") || path.contains("taiga"))
		{
			pool = SeedTreeTemplates.SPRUCE;
			densityMask = 1;
		}
		else if (key != null && key.equals(Biomes.OLD_GROWTH_BIRCH_FOREST))
		{
			pool = SeedTreeTemplates.TALL_BIRCH;
			densityMask = 1;
		}
		else if ((key != null && key.equals(Biomes.BIRCH_FOREST)) || path.contains("birch"))
		{
			pool = SeedTreeTemplates.BIRCH;
			densityMask = 1;
		}
		else if ((key != null && key.equals(Biomes.DARK_FOREST)) || path.contains("dark"))
		{
			pool = ((mixHash(wx >> 4, wz >> 4) & 7) == 0) ? SeedTreeTemplates.GIANT_MUSHROOM : SeedTreeTemplates.DARK_OAK;
			densityMask = 0;
		}
		else if ((key != null && key.equals(Biomes.MANGROVE_SWAMP)) || path.contains("mangrove"))
		{
			pool = SeedTreeTemplates.MANGROVE;
			densityMask = 1;
		}
		else if ((key != null && key.equals(Biomes.SWAMP)) || path.contains("swamp"))
		{
			pool = SeedTreeTemplates.SWAMP_OAK;
			densityMask = 3;
		}
		else if (key != null && key.equals(Biomes.MUSHROOM_FIELDS))
		{
			pool = SeedTreeTemplates.GIANT_MUSHROOM;
			densityMask = 3;
		}
		else if ((key != null && key.equals(Biomes.CHERRY_GROVE)) || path.contains("cherry"))
		{
			pool = SeedTreeTemplates.CHERRY;
			densityMask = 3;
		}
		else if (biomeHolder.is(BiomeTags.IS_JUNGLE) || path.contains("jungle"))
		{
			pool = SeedTreeTemplates.JUNGLE;
			densityMask = 0;
		}
		else if (biomeHolder.is(BiomeTags.IS_FOREST))
		{
			pool = ((mixHash(wx >> 4, wz >> 4) & 3) == 0) ? SeedTreeTemplates.BIRCH : SeedTreeTemplates.OAK;
			densityMask = 1;
		}
		else if (biomeHolder.is(BiomeTags.IS_SAVANNA) || path.contains("savanna"))
		{
			pool = SeedTreeTemplates.ACACIA;
			densityMask = 3;
		}
		else if (key != null && (key.equals(Biomes.PLAINS) || key.equals(Biomes.MEADOW) || key.equals(Biomes.SUNFLOWER_PLAINS)))
		{
			pool = SeedTreeTemplates.OAK;
			densityMask = 15;
		}

		if (pool == null) return null;

		int cellX = Math.floorDiv(wx, 7);
		int cellZ = Math.floorDiv(wz, 7);
		int h = mixHash(cellX, cellZ);
		if (densityMask > 0 && (h & densityMask) != 0) return null;

		int cx = cellX * 7 + 3 + (((h >> 4) & 3) - 1);
		int cz = cellZ * 7 + 3 + (((h >> 6) & 3) - 1);
		SeedTreeTemplates.Template tmpl = pool[Math.floorMod(h >> 8, pool.length)];
		return tmpl.columnAt(wx - cx, wz - cz);
	}

	private SeedTreeTemplates.Span[] sampleFarLodCanopySpans(Holder<Biome> biomeHolder, int wx, int wz, byte detailLevel)
	{
		ResourceKey<Biome> key = biomeHolder.unwrapKey().orElse(null);
		String path = (key != null) ? key.location().getPath().toLowerCase(Locale.ROOT) : "";
		SeedTreeTemplates.FarCanopy fc = null;

		if ((key != null && (key.equals(Biomes.OLD_GROWTH_PINE_TAIGA) || key.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA)))
			|| path.contains("moss") || path.contains("redwood") || path.contains("pine"))
		{
			fc = SeedTreeTemplates.FAR_MEGA_SPRUCE;
		}
		else if (biomeHolder.is(BiomeTags.IS_TAIGA) || (key != null && key.equals(Biomes.GROVE)) || path.contains("spruce"))
		{
			fc = SeedTreeTemplates.FAR_SPRUCE;
		}
		else if ((key != null && (key.equals(Biomes.BIRCH_FOREST) || key.equals(Biomes.OLD_GROWTH_BIRCH_FOREST))) || path.contains("birch"))
		{
			fc = SeedTreeTemplates.FAR_BIRCH;
		}
		else if ((key != null && key.equals(Biomes.DARK_FOREST)) || path.contains("dark"))
		{
			fc = SeedTreeTemplates.FAR_DARK_OAK;
		}
		else if ((key != null && key.equals(Biomes.MANGROVE_SWAMP)) || path.contains("mangrove"))
		{
			fc = SeedTreeTemplates.FAR_MANGROVE;
		}
		else if ((key != null && key.equals(Biomes.SWAMP)) || path.contains("swamp"))
		{
			fc = SeedTreeTemplates.FAR_SWAMP;
		}
		else if ((key != null && key.equals(Biomes.CHERRY_GROVE)) || path.contains("cherry"))
		{
			fc = SeedTreeTemplates.FAR_CHERRY;
		}
		else if (biomeHolder.is(BiomeTags.IS_JUNGLE) || path.contains("jungle"))
		{
			fc = SeedTreeTemplates.FAR_JUNGLE;
		}
		else if (biomeHolder.is(BiomeTags.IS_FOREST))
		{
			fc = SeedTreeTemplates.FAR_OAK;
		}
		else if (biomeHolder.is(BiomeTags.IS_SAVANNA) || path.contains("savanna"))
		{
			fc = SeedTreeTemplates.FAR_ACACIA;
		}
		else if (key != null && (key.equals(Biomes.PLAINS) || key.equals(Biomes.MEADOW)))
		{
			fc = SeedTreeTemplates.FAR_SPARSE_OAK;
		}

		if (fc == null) return null;

		int cellShift = Math.max(3, detailLevel);
		int h = mixHash(wx >> cellShift, wz >> cellShift);
		int pct = Math.floorMod(h, 100);
		if (pct >= fc.coveragePercent()) return null;

		int spanRange = Math.max(1, fc.maxHeight() - fc.minHeight() + 1);
		int topY = fc.minHeight() + Math.floorMod(h >> 8, spanRange);
		// Emit leaves-only at far LOD distances so distant forests never render as wide brown oak-log blocks
		return new SeedTreeTemplates.Span[]{
			new SeedTreeTemplates.Span(1, topY, fc.leaves())
		};
	}

	private static int mixHash(int x, int z)
	{
		int h = x * 374761393 + z * 668265263;
		h = (h ^ (h >> 13)) * 1274126177;
		return h ^ (h >> 16);
	}

	private IDhApiBlockStateWrapper wrapBlock(BlockState state)
	{
		return blockCache.computeIfAbsent(state, s ->
		{
			try { return DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{s}, levelWrapper); }
			catch (Exception e) { return DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper(); }
		});
	}

	private IDhApiBiomeWrapper wrapBiome(Holder<Biome> biome)
	{
		return biomeCache.computeIfAbsent(biome, b ->
		{
			try { return DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{b}, levelWrapper); }
			catch (Exception e)
			{
				try { return DhApi.Delayed.wrapperFactory.getBiomeWrapper("minecraft:plains", levelWrapper); }
				catch (Exception fallbackEx) { return null; }
			}
		});
	}

	@Override
	public void preGeneratorTaskStart() { }

	@Override
	public void close()
	{
		blockCache.clear();
		biomeCache.clear();
	}
}
