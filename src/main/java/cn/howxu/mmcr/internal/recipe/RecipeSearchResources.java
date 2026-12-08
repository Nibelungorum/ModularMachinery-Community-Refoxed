package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/** Capture-local resource index. Native objects and predicates never enter the worker snapshot.
 * @author howxu <dev@howxu.cn>
 */
public final class RecipeSearchResources {
    private final Map<ResourceLocation, Set<AsyncResourceValue>> universe = new HashMap<>();
    private final Map<ResourceLocation, Map<ResourceLocation, Set<AsyncResourceValue>>> byId = new HashMap<>();
    private final Map<ResourceLocation, Map<Object, List<ResourceLocation>>> memberships = new HashMap<>();
    private final Map<Class<?>, Map<AsyncResourceValue, Object>> decoded = new HashMap<>();

    void add(ResourceLocation type, AsyncResourceValue value) {
        if (!universe.computeIfAbsent(type, ignored -> new LinkedHashSet<>()).add(value)) return;
        byId.computeIfAbsent(type, ignored -> new HashMap<>())
                .computeIfAbsent(value.resourceId(), ignored -> new LinkedHashSet<>()).add(value);
    }

    public Set<AsyncResourceValue> all(ResourceLocation type) { return universe.getOrDefault(type, Set.of()); }

    Set<AsyncResourceValue> all(Set<ResourceLocation> families) {
        if (families.size() == 1) return all(families.iterator().next());
        Set<AsyncResourceValue> result = new LinkedHashSet<>();
        for (var family : families) result.addAll(all(family));
        return result;
    }

    public Set<AsyncResourceValue> selected(ResourceLocation type, Object predicate, Supplier<List<ResourceLocation>> ids) {
        var buckets = byId.getOrDefault(type, Map.of());
        Set<AsyncResourceValue> result = new LinkedHashSet<>();
        var members = memberships.computeIfAbsent(type, ignored -> new IdentityHashMap<>());
        for (var id : members.computeIfAbsent(predicate, ignored -> ids.get())) result.addAll(buckets.getOrDefault(id, Set.of()));
        return result;
    }

    /** Ingredients must not mutate the stack they inspect. */
    public <T> T decode(Class<T> type, AsyncResourceValue value, Function<AsyncResourceValue, T> decoder) {
        return type.cast(decoded.computeIfAbsent(type, ignored -> new HashMap<>()).computeIfAbsent(value, decoder));
    }

    public Set<AsyncResourceValue> matching(RecipeSearchInput.Resource requirement) { return requirement.matchingResources(this); }
}
