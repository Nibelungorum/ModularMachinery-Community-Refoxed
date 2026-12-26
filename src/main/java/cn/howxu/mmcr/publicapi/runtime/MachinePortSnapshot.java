package cn.howxu.mmcr.publicapi.runtime;

import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** One capability and direction at a physical port. Heat uses heat() instead of integer slots. */
public record MachinePortSnapshot(BlockPos position, IoDirection direction, ResourceLocation type, List<String> tags,
                                  String unit, boolean readable, List<MachineStorageSnapshot> storages,
                                  @Nullable HeatState heat) {
    public MachinePortSnapshot {
        position = position.immutable();
        tags = List.copyOf(tags);
        storages = List.copyOf(storages);
    }
}
