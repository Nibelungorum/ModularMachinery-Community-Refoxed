package cn.howxu.mmcr.internal.runtime;

import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.TranslatableEnum;

/**
 * Accepted values of the legacy machine.work_mode config entry; not an execution policy.
 *
 * @author howxu <dev@howxu.cn>
 */
public enum MachineWorkMode implements TranslatableEnum {
    ASYNC,
    SEMI_SYNC,
    SYNC;

    @Override
    public Component getTranslatedName() {
        return Component.translatable("mmcr.configuration.server.machine.work_mode." + name().toLowerCase());
    }
}
