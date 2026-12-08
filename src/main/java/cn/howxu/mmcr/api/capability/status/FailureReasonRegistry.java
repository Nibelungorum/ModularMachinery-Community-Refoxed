package cn.howxu.mmcr.api.capability.status;

import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Registry for stable execution failure reasons.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class FailureReasonRegistry {
    private static final Map<ResourceLocation, FailureReason> REASONS = new LinkedHashMap<>();
    private static boolean frozen;
    private static Map<ResourceLocation, FailureReason> snapshot;

    private FailureReasonRegistry() {
    }

    public static synchronized void register(FailureReason reason) {
        if (reason == null) throw new IllegalArgumentException("reason must not be null");
        if (frozen) throw new IllegalStateException("Failure reason registry is frozen");
        if (REASONS.putIfAbsent(reason.id(), reason) != null) {
            throw new IllegalArgumentException("Duplicate failure reason: " + reason.id());
        }
        snapshot = null;
    }

    /** Captured once per registry revision; workers never consult a live registry. */
    public static synchronized Map<ResourceLocation, FailureReason> snapshot() {
        if (snapshot == null) snapshot = Map.copyOf(REASONS);
        return snapshot;
    }

    public static synchronized FailureReason find(ResourceLocation id) {
        return id == null ? null : REASONS.get(id);
    }

    public static synchronized FailureReason resolve(ResourceLocation id) {
        FailureReason reason = find(id);
        return reason == null ? BuiltinFailureReasons.UNKNOWN : reason;
    }

    public static synchronized void freeze() {
        frozen = true;
    }

    public static synchronized boolean isFrozen() {
        return frozen;
    }

    public static synchronized void clearForTesting() {
        REASONS.clear();
        snapshot = null;
        frozen = false;
    }
}
