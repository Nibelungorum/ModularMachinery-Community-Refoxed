package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.recipe.RecipeSyncCodec;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.MMCR;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry of requirement types used by recipe planning.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RequirementHandlerRegistry {
    private static final Map<RequirementType<?>, RequirementHandler<?>> HANDLERS = new ConcurrentHashMap<>();
    private static final Map<Identifier, RequirementType<?>> CANONICAL_TYPES = new ConcurrentHashMap<>();
    private static final Object MUTATION_LOCK = new Object();
    private static final List<Identifier> BUILT_IN_IDS = List.of(
            Identifier.fromNamespaceAndPath("minecraft", "item"),
            Identifier.fromNamespaceAndPath("minecraft", "fluid"),
            Identifier.fromNamespaceAndPath("neoforge", "energy"),
            MMCR.id("smart_interface"),
            MMCR.id("level"),
            MMCR.id("stage"),
            Identifier.withDefaultNamespace("dimension"),
            Identifier.withDefaultNamespace("biome"),
            Identifier.withDefaultNamespace("position"),
            Identifier.withDefaultNamespace("weather"),
            Identifier.withDefaultNamespace("time"));

    private RequirementHandlerRegistry() {
    }

    public static <R extends MachineRequirement> void register(RequirementType<R> type) {
        if (type == null) throw new IllegalArgumentException("type must not be null");
        if (type.id() == null) throw new IllegalArgumentException("type id must not be null");
        if (type.codec() == null) throw new IllegalArgumentException("type codec must not be null");
        validateSyncCodec(type.syncCodec());
        RequirementHandler<R> handler = type.handler();
        if (handler == null) throw new IllegalArgumentException("type handler must not be null");
        if (isBuiltIn(type.id())) throw new IllegalArgumentException("built-in requirement type is reserved: " + type.id());
        synchronized (MUTATION_LOCK) {
            if (CANONICAL_TYPES.containsKey(type.id())) {
                throw new IllegalArgumentException("Duplicate requirement handler type: " + type.id());
            }
            CANONICAL_TYPES.put(type.id(), type);
            HANDLERS.put(type, handler);
        }
    }

    public static RequirementHandler<?> handlerFor(RequirementType<?> type) {
        if (type == null) throw new IllegalArgumentException("type must not be null");
        RequirementType<?> canonical = canonicalType(type);
        return canonical == null || canonical != type ? null : HANDLERS.get(canonical);
    }

    public static RequirementType<?> canonicalType(RequirementType<?> type) {
        if (type == null) throw new IllegalArgumentException("type must not be null");
        RequirementType<?> canonical = CANONICAL_TYPES.get(type.id());
        if (canonical == null && isBuiltIn(type.id())) {
            registerBuiltIns();
            canonical = CANONICAL_TYPES.get(type.id());
        }
        return canonical;
    }

    public static RequirementType<?> typeFor(Identifier id) {
        if (id == null) throw new IllegalArgumentException("id must not be null");
        RequirementType<?> type = CANONICAL_TYPES.get(id);
        if (type == null && isBuiltIn(id)) {
            registerBuiltIns();
            type = CANONICAL_TYPES.get(id);
        }
        return type;
    }

    public static List<RequirementHandler.ResourceWakeup> resourceWakeupsFor(MachineRequirement requirement) {
        if (requirement == null) throw new IllegalArgumentException("requirement must not be null");
        RequirementType<?> canonical = canonicalType(requirement.type());
        if (canonical == null || canonical != requirement.type()) return List.of();
        return resourceWakeups(canonical, requirement);
    }

    public static SearchDemand captureSearch(MachineRequirement requirement) {
        return dispatch(requirement, RequirementHandler::captureSearch);
    }

    public static TickCapture.Demand captureTick(MachineRequirement requirement, long parallelism, TickCapture capture) {
        return dispatch(requirement, (handler, value) -> handler.captureTick(value, parallelism, capture));
    }

    static OptionalLong prefetchEnergyPerTick(MachineRequirement requirement) {
        OptionalLong rate = dispatch(requirement, RequirementHandler::prefetchEnergyPerTick);
        return rate == null ? OptionalLong.empty() : rate;
    }

    public static MachineRequirement applyModifiers(MachineRequirement requirement,
                                                    List<RecipeModifier> modifiers) {
        return dispatch(requirement, (handler, value) -> handler.applyModifiers(value, modifiers));
    }

    public static MachineRequirement applyLevelModifiers(MachineRequirement requirement,
                                                         double energyMultiplier, double outputMultiplier) {
        return dispatch(requirement, (handler, value) ->
                handler.applyLevelModifiers(value, energyMultiplier, outputMultiplier));
    }

    public static List<SearchOverlap> captureOverlap(MachineRequirement requirement) {
        return dispatch(requirement, RequirementHandler::captureOverlap);
    }

    public static boolean overlaps(MachineRequirement requirement, MachineRequirement other) {
        if (requirement == null || other == null) return false;
        return dispatch(requirement, (handler, value) -> handler.overlaps(value, other));
    }

    public static void registerBuiltIns() {
        registerBuiltIn(ItemRequirement.TYPE);
        registerBuiltIn(FluidRequirement.TYPE);
        registerBuiltIn(EnergyRequirement.TYPE);
        registerBuiltIn(SmartInterfaceRequirement.TYPE);
        registerBuiltIn(LevelRequirement.TYPE);
        registerBuiltIn(StageRequirement.TYPE);
        registerBuiltIn(DimensionRequirement.TYPE);
        registerBuiltIn(BiomeRequirement.TYPE);
        registerBuiltIn(PositionRequirement.TYPE);
        registerBuiltIn(WeatherRequirement.TYPE);
        registerBuiltIn(TimeRequirement.TYPE);
    }

    /**
     * Starts a test scope that removes custom registrations on entry and exit while retaining built-ins.
     *
     * @return an auto-closeable registry scope
     */
    public static TestScope openTestScope() {
        synchronized (MUTATION_LOCK) {
            clearCustomTypes();
        }
        return new TestScope();
    }

    public static final class TestScope implements AutoCloseable {
        private boolean closed;

        private TestScope() {
        }

        @Override
        public void close() {
            if (closed) return;
            synchronized (MUTATION_LOCK) {
                clearCustomTypes();
                closed = true;
            }
        }
    }

    private static void registerBuiltIn(RequirementType<?> type) {
        synchronized (MUTATION_LOCK) {
            RequirementType<?> existing = CANONICAL_TYPES.putIfAbsent(type.id(), type);
            if (existing == null) {
                HANDLERS.put(type, type.handler());
            } else if (existing != type) {
                throw new IllegalStateException("Conflicting built-in requirement type: " + type.id());
            }
        }
    }

    private static void clearCustomTypes() {
        CANONICAL_TYPES.keySet().removeIf(id -> !isBuiltIn(id));
        HANDLERS.keySet().removeIf(type -> !isBuiltIn(type.id()));
    }

    private static boolean isBuiltIn(Identifier id) {
        return BUILT_IN_IDS.contains(id);
    }

    private static void validateSyncCodec(RecipeSyncCodec<?> codec) {
        if (codec == null || codec.maxPayloadSize() < 1 || codec.maxPayloadSize() > RecipeSyncCodec.DEFAULT_MAX_PAYLOAD_SIZE) {
            throw new IllegalArgumentException("type sync codec must define a bounded payload limit");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> T dispatch(MachineRequirement requirement, HandlerCall<T> call) {
        if (requirement == null || requirement.type() == null) return null;
        RequirementHandler<?> handler = handlerFor(requirement.type());
        return handler == null ? null : call.apply(handler, requirement);
    }

    @FunctionalInterface
    private interface HandlerCall<T> {
        T apply(RequirementHandler handler, MachineRequirement requirement);
    }

    @SuppressWarnings("unchecked")
    private static <R extends MachineRequirement> List<RequirementHandler.ResourceWakeup> resourceWakeups(
            RequirementType<R> type, MachineRequirement requirement) {
        return type.handler().resourceWakeups((R) requirement);
    }

    public static boolean supportsInputDebit(MachineRequirement requirement) {
        return requirement.io().isInput() && Boolean.TRUE.equals(dispatch(requirement, (handler, value) -> handler.supportsInputDebit(value)));
    }

}
