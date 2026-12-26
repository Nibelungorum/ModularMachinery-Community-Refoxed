package cn.howxu.mmcr.publicapi.runtime;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Slot or tank. Empty slots and energy have no resource ID; null capacity means unknown. */
public record MachineStorageSnapshot(int index, @Nullable ResourceLocation resourceId, long amount, @Nullable Long capacity) {}
