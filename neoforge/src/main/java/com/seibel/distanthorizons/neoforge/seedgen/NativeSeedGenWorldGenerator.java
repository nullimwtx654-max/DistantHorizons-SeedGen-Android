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
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * High-speed native SeedGen world generator built directly into Distant Horizons (NeoForge 1.21.1).
 * Samples Minecraft's exact {@link NoiseBasedChunkGenerator#getBaseHeight} on a 4-block cell grid
 * with bilinear interpolation and 4x4 quart biome caching (~14x-16x faster than per-block sampling),
 * plus both normal-detail and far-LOD tree models.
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

		DensityFunction finalDensity = randomState.router().finalDensity();

		// 1. Pre-sample surface heights on a 4-block cell grid when stride < 4 (14x faster than per-block getBaseHeight)
		boolean useGridInterp = stride < 4;
		int gridStep = 4;
		int gridW = useGridInterp ? (blockSpan / gridStep) + 1 : 0;
		int[] heightGrid = useGridInterp ? new int[gridW * gridW] : null;
		if (useGridInterp)
		{
			for (int gz = 0; gz < gridW; gz++)
			{
				int wz = baseBlockZ + gz * gridStep;
				int rowOff = gz * gridW;
				for (int gx = 0; gx < gridW; gx++)
				{
					int wx = baseBlockX + gx * gridStep;
					heightGrid[rowOff + gx] = sampleSurfaceY(finalDensity, wx, wz);
				}
			}
		}

		// 2. Pre-sample biomes on Minecraft's native 4x4 quart grid when stride < 4 (16x fewer BiomeSource calls)
		int quartW = useGridInterp ? (blockSpan / 4) : 0;
		Holder<Biome>[] biomeGrid = useGridInterp ? (Holder<Biome>[]) new Holder[quartW * quartW] : null;
		IDhApiBiomeWrapper[] biomeWrapGrid = useGridInterp ? new IDhApiBiomeWrapper[quartW * quartW] : null;
		if (useGridInterp)
		{
			for (int qz = 0; qz < quartW; qz++)
			{
				int wz = baseBlockZ + qz * 4 + 2;
				int rowOff = qz * quartW;
				int hRowOff = qz * gridW;
				for (int qx = 0; qx < quartW; qx++)
				{
					int wx = baseBlockX + qx * 4 + 2;
					int sampleH = heightGrid[hRowOff + qx];
					int biomeY = (sampleH == Integer.MIN_VALUE) ? 64
						: ((!isNether && !isEnd && sampleH < seaLevel) ? seaLevel : sampleH);
					Holder<Biome> bh = biomeSource.getNoiseBiome(
						QuartPos.fromBlock(wx), QuartPos.fromBlock(biomeY), QuartPos.fromBlock(wz), randomState.sampler());
					biomeGrid[rowOff + qx] = bh;
					biomeWrapGrid[rowOff + qx] = wrapBiome(bh);
				}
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

			for (int relX = 0; relX < width; relX++)
			{
				int localX = relX * stride + (stride >> 1);
				int wx = baseBlockX + localX;
				col.clear();

				int surfaceY;
				if (useGridInterp)
				{
					surfaceY = interpolateHeight(heightGrid, gridW, localX, localZ);
				}
				else
				{
					surfaceY = sampleSurfaceY(finalDensity, wx, wz);
				}

				Holder<Biome> biomeHolder;
				IDhApiBiomeWrapper biomeWrap;
				if (useGridInterp)
				{
					int qx = Math.min(quartW - 1, localX >> 2);
					int qz = Math.min(quartW - 1, localZ >> 2);
					int qIdx = qz * quartW + qx;
					biomeHolder = biomeGrid[qIdx];
					biomeWrap = biomeWrapGrid[qIdx];
				}
				else
				{
					int biomeY = (surfaceY == Integer.MIN_VALUE) ? 64
						: ((!isNether && !isEnd && surfaceY < seaLevel) ? seaLevel : surfaceY);
					biomeHolder = biomeSource.getNoiseBiome(
						QuartPos.fromBlock(wx), QuartPos.fromBlock(biomeY), QuartPos.fromBlock(wz), randomState.sampler());
					biomeWrap = wrapBiome(biomeHolder);
				}

				if (surfaceY == Integer.MIN_VALUE)
				{
					col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, minY, maxY, airWrap, biomeWrap));
					dataSource.setApiDataPointColumn(relX, relZ, EDhApiWorldGenerationStep.LIGHT, col);
					continue;
				}

				boolean isWater = !isNether && !isEnd && surfaceY < seaLevel;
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
				// Far-LOD canopy cluster models (detailLevel 3..4) so distant forests stay full & varied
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

				if (isWater)
				{
					int waterTop = seaLevel + 1;
					if (cursorTop > waterTop)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 15, waterTop, cursorTop, airWrap, biomeWrap));
					}
					if (waterTop > topSolidY)
					{
						col.add(DhApiTerrainDataPoint.create(detailLevel, 0, 13, topSolidY, waterTop, waterWrap, biomeWrap));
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

	private static int interpolateHeight(int[] heightGrid, int gridW, int localX, int localZ)
	{
		int gx = localX >> 2;
		int gz = localZ >> 2;
		int fx = localX & 3;
		int fz = localZ & 3;

		int idx = gz * gridW + gx;
		int h00 = heightGrid[idx];
		if (fx == 0 && fz == 0) return h00;

		int h10 = heightGrid[idx + 1];
		int h01 = heightGrid[idx + gridW];
		int h11 = heightGrid[idx + gridW + 1];

		// Preserve razor-sharp void edges in The End
		if (h00 == Integer.MIN_VALUE || h10 == Integer.MIN_VALUE || h01 == Integer.MIN_VALUE || h11 == Integer.MIN_VALUE)
		{
			return (fx < 2) ? ((fz < 2) ? h00 : h01) : ((fz < 2) ? h10 : h11);
		}

		int top = h00 * (4 - fx) + h10 * fx;
		int bot = h01 * (4 - fx) + h11 * fx;
		return (top * (4 - fz) + bot * fz + 8) >> 4;
	}

	private int sampleSurfaceY(DensityFunction finalDensity, int x, int z)
	{
		if (!isNether)
		{
			int topExcl = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, serverLevel, randomState);
			if (isEnd && topExcl <= minY + 1)
			{
				return Integer.MIN_VALUE;
			}
			return Math.max(minY, topExcl - 1);
		}

		int scanTop = Math.min(116, maxY - 4);
		int scanBot = Math.max(minY + 4, 24);
		int prevY = scanTop;
		double prevD = finalDensity.compute(new DensityFunction.SinglePointContext(x, prevY, z));
		if (prevD > 0.0)
		{
			for (int y = scanTop - 8; y >= scanBot; y -= 8)
			{
				double d = finalDensity.compute(new DensityFunction.SinglePointContext(x, y, z));
				if (d <= 0.0)
				{
					prevY = y;
					prevD = d;
					break;
				}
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

	private record SurfacePair(BlockState top, BlockState filler) { }

	private SurfacePair resolveOverworldSurface(Holder<Biome> biomeHolder, BlockPos pos, int y)
	{
		Biome biome = biomeHolder.value();
		ResourceKey<Biome> key = biomeHolder.unwrapKey().orElse(null);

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
		if (key != null && (key.equals(Biomes.DESERT) || key.equals(Biomes.BEACH))
			|| (y <= seaLevel + 2 && biome.getBaseTemperature() >= 0.25f))
		{
			return new SurfacePair(Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState());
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
			|| key.equals(Biomes.WINDSWEPT_GRAVELLY_HILLS)))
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
		else if (key != null && (key.equals(Biomes.OLD_GROWTH_PINE_TAIGA) || key.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA)))
		{
			pool = SeedTreeTemplates.MEGA_SPRUCE;
			densityMask = 1;
		}
		else if (biomeHolder.is(BiomeTags.IS_TAIGA))
		{
			pool = SeedTreeTemplates.SPRUCE;
			densityMask = 1;
		}
		else if (key != null && key.equals(Biomes.OLD_GROWTH_BIRCH_FOREST))
		{
			pool = SeedTreeTemplates.TALL_BIRCH;
			densityMask = 1;
		}
		else if (key != null && key.equals(Biomes.BIRCH_FOREST))
		{
			pool = SeedTreeTemplates.BIRCH;
			densityMask = 1;
		}
		else if (key != null && key.equals(Biomes.DARK_FOREST))
		{
			pool = ((mixHash(wx >> 4, wz >> 4) & 7) == 0) ? SeedTreeTemplates.GIANT_MUSHROOM : SeedTreeTemplates.DARK_OAK;
			densityMask = 0; // dense roofed forest canopy
		}
		else if (key != null && key.equals(Biomes.MANGROVE_SWAMP))
		{
			pool = SeedTreeTemplates.MANGROVE;
			densityMask = 1;
		}
		else if (key != null && key.equals(Biomes.SWAMP))
		{
			pool = SeedTreeTemplates.SWAMP_OAK;
			densityMask = 3;
		}
		else if (key != null && key.equals(Biomes.MUSHROOM_FIELDS))
		{
			pool = SeedTreeTemplates.GIANT_MUSHROOM;
			densityMask = 3;
		}
		else if (key != null && key.equals(Biomes.CHERRY_GROVE))
		{
			pool = SeedTreeTemplates.CHERRY;
			densityMask = 3;
		}
		else if (biomeHolder.is(BiomeTags.IS_JUNGLE))
		{
			pool = SeedTreeTemplates.JUNGLE;
			densityMask = 0;
		}
		else if (biomeHolder.is(BiomeTags.IS_FOREST))
		{
			pool = ((mixHash(wx >> 4, wz >> 4) & 3) == 0) ? SeedTreeTemplates.BIRCH : SeedTreeTemplates.OAK;
			densityMask = 1;
		}
		else if (biomeHolder.is(BiomeTags.IS_SAVANNA))
		{
			pool = SeedTreeTemplates.ACACIA;
			densityMask = 3;
		}
		else if (key != null && (key.equals(Biomes.PLAINS) || key.equals(Biomes.MEADOW) || key.equals(Biomes.SUNFLOWER_PLAINS)))
		{
			pool = SeedTreeTemplates.OAK;
			densityMask = 15; // sparse isolated plains trees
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
		SeedTreeTemplates.FarCanopy fc = null;

		if (key != null && (key.equals(Biomes.OLD_GROWTH_PINE_TAIGA) || key.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA)))
		{
			fc = SeedTreeTemplates.FAR_MEGA_SPRUCE;
		}
		else if (biomeHolder.is(BiomeTags.IS_TAIGA) || (key != null && key.equals(Biomes.GROVE)))
		{
			fc = SeedTreeTemplates.FAR_SPRUCE;
		}
		else if (key != null && (key.equals(Biomes.BIRCH_FOREST) || key.equals(Biomes.OLD_GROWTH_BIRCH_FOREST)))
		{
			fc = SeedTreeTemplates.FAR_BIRCH;
		}
		else if (key != null && key.equals(Biomes.DARK_FOREST))
		{
			fc = SeedTreeTemplates.FAR_DARK_OAK;
		}
		else if (key != null && key.equals(Biomes.MANGROVE_SWAMP))
		{
			fc = SeedTreeTemplates.FAR_MANGROVE;
		}
		else if (key != null && key.equals(Biomes.SWAMP))
		{
			fc = SeedTreeTemplates.FAR_SWAMP;
		}
		else if (key != null && key.equals(Biomes.CHERRY_GROVE))
		{
			fc = SeedTreeTemplates.FAR_CHERRY;
		}
		else if (biomeHolder.is(BiomeTags.IS_JUNGLE))
		{
			fc = SeedTreeTemplates.FAR_JUNGLE;
		}
		else if (biomeHolder.is(BiomeTags.IS_FOREST))
		{
			fc = SeedTreeTemplates.FAR_OAK;
		}
		else if (biomeHolder.is(BiomeTags.IS_SAVANNA))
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
		int trunkH = Math.max(2, topY / 3);
		return new SeedTreeTemplates.Span[]{
			new SeedTreeTemplates.Span(trunkH, topY, fc.leaves()),
			new SeedTreeTemplates.Span(0, trunkH, fc.log())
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
