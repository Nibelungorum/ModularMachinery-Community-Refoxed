package cn.howxu.mmcr.api.controller;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.api.PublicApiBootstrap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Server-side registry for controller screen text handlers.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class ControllerScreenTextRegistry {
    // Publish immutable per-machine handler lists on registration, not on every controller tick.
    private static volatile Map<ResourceLocation, List<Entry>> handlersByMachine = Map.of();

    private ControllerScreenTextRegistry() {
    }

    public static synchronized Registration register(ResourceLocation machineId,
                                                     ControllerScreenTextHandler handler) {
        requireMutationThread("register");
        return add(machineId, handler);
    }

    public static boolean hasHandlers(ResourceLocation machineId) {
        return handlersByMachine.containsKey(machineId);
    }

    public static void apply(ControllerRuntimeContext context) {
        Objects.requireNonNull(context, "context");
        List<Entry> handlers = handlersByMachine.getOrDefault(context.machineId(), List.of());
        for (Entry entry : handlers) {
            if (!entry.isRegistered()) continue;
            try {
                entry.handler().apply(context);
            } catch (RuntimeException exception) {
                MMCR.LOG.error("Controller screen text handler failed for machine " + context.machineId(), exception);
            }
        }
    }

    /** Test-only helper. Never call from production code. */
    static synchronized void clearForTesting() {
        handlersByMachine.values().forEach(list -> list.forEach(Entry::deactivateInternal));
        handlersByMachine = Map.of();
    }

    private static Registration add(ResourceLocation machineId, ControllerScreenTextHandler handler) {
        Objects.requireNonNull(machineId, "machineId");
        Objects.requireNonNull(handler, "handler");
        Entry entry = new Entry(machineId, handler);
        List<Entry> entries = new ArrayList<>(handlersByMachine.getOrDefault(machineId, List.of()));
        entries.add(entry);
        publish(machineId, entries);
        return entry;
    }

    private static void publish(ResourceLocation machineId, List<Entry> entries) {
        var next = new LinkedHashMap<>(handlersByMachine);
        if (entries.isEmpty()) next.remove(machineId);
        else next.put(machineId, List.copyOf(entries));
        handlersByMachine = Map.copyOf(next);
    }

    private static void requireMutationThread(String operation) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            requireServerThread(server, operation);
            return;
        }
        if (PublicApiBootstrap.isRegistrationOpen()) return;
        throw new IllegalStateException(operation + " requires the server thread");
    }

    private static void requireServerThread(String operation) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) throw new IllegalStateException(operation + " requires the server thread");
        requireServerThread(server, operation);
    }

    private static void requireServerThread(MinecraftServer server, String operation) {
        if (!server.isSameThread()) {
            throw new IllegalStateException(operation + " must run on the server thread");
        }
    }

    public interface Registration {
        void unregister();
    }

    private static final class Entry implements Registration {
        private final ResourceLocation machineId;
        private final ControllerScreenTextHandler handler;
        private volatile boolean registered = true;

        private Entry(ResourceLocation machineId, ControllerScreenTextHandler handler) {
            this.machineId = machineId;
            this.handler = handler;
        }

        private ResourceLocation machineId() {
            return machineId;
        }

        private ControllerScreenTextHandler handler() {
            return handler;
        }

        @Override
        public void unregister() {
            synchronized (ControllerScreenTextRegistry.class) {
                if (!registered) return;
                requireMutationThread("unregister");
                unregisterInternal();
            }
        }

        private void unregisterInternal() {
            if (!registered) return;
            deactivateInternal();
            var entries = new ArrayList<>(handlersByMachine.get(machineId));
            entries.remove(this);
            publish(machineId, entries);
        }

        private void deactivateInternal() {
            registered = false;
        }

        private boolean isRegistered() {
            return registered;
        }
    }
}
