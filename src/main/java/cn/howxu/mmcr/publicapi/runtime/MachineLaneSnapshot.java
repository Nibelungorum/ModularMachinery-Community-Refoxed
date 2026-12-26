package cn.howxu.mmcr.publicapi.runtime;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/** One recipe lane. An idle lane has no recipe and zero progress. */
public record MachineLaneSnapshot(String laneId, @Nullable Identifier recipeId, int tick, int totalTick,
                                  long parallelism, @Nullable RuntimeFailure failure) {}
