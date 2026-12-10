package cn.howxu.mmcr.test;

import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.runtime.MachineWorkMode;
import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForgeConfig;

/** Provides configuration setup that simulates entering a world in tests.
 * @author howxu <dev@howxu.cn>
 */
public final class ConfigTestSupport {
    private ConfigTestSupport() {
    }

    public static void ensureServerConfigLoaded() throws ReflectiveOperationException {
        ensureLoaded(ServerConfig.SPEC);
    }

    private static void ensureLoaded(ModConfigSpec spec) throws ReflectiveOperationException {
        if (spec.isLoaded()) return;
        var config = CommentedConfig.inMemory();
        spec.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        spec.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
    }

    public static AutoCloseable withLoadedConfig(ModConfigSpec spec) throws ReflectiveOperationException {
        boolean loaded = spec.isLoaded();
        ensureLoaded(spec);
        return () -> { if (!loaded) spec.acceptConfig(null); };
    }

    public static AutoCloseable removeErroringBlockEntities(boolean remove) throws ReflectiveOperationException {
        var field = NeoForgeConfig.class.getDeclaredField("serverSpec");
        field.setAccessible(true);
        var spec = (ModConfigSpec) field.get(null);
        boolean loaded = spec.isLoaded();
        ensureLoaded(spec);
        var value = NeoForgeConfig.SERVER.removeErroringBlockEntities;
        boolean previous = value.get();
        value.set(remove);
        value.clearCache(); // NeoForge applies this setting on world restart.
        return () -> {
            value.set(previous);
            value.clearCache();
            if (!loaded) spec.acceptConfig(null);
        };
    }

    public static WorkModeScope openMachineWorkMode(MachineWorkMode mode) throws ReflectiveOperationException {
        boolean loaded = ServerConfig.SPEC.isLoaded();
        ensureServerConfigLoaded();
        ServerConfig.MACHINE_WORK_MODE.clearCache();
        var previous = ServerConfig.MACHINE_WORK_MODE.get();
        setMachineWorkMode(mode);
        return new WorkModeScope(previous, loaded);
    }

    /** Restores the test's configuration state, including an originally unloaded spec.
     * @author howxu <dev@howxu.cn>
     */
    public record WorkModeScope(MachineWorkMode previous, boolean loaded) implements AutoCloseable {
        @Override public void close() {
            if (loaded) setMachineWorkMode(previous);
            else ServerConfig.SPEC.acceptConfig(null);
        }
    }

    public static void setMachineWorkMode(MachineWorkMode mode) {
        ServerConfig.MACHINE_WORK_MODE.clearCache();
        ServerConfig.MACHINE_WORK_MODE.set(mode);
    }
}
