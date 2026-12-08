package cn.howxu.mmcr.internal.multiblock;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Server-thread ownership graph for formed multiblock components.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class StructureClaimRegistry {
    private static final Map<ServerLevel, StructureClaimRegistry> REGISTRIES = new WeakHashMap<>();
    private final Map<BlockPos, Set<BlockPos>> ownersByComponent = new LinkedHashMap<>();
    private final Map<BlockPos, Set<Claim>> claimsByController = new LinkedHashMap<>();
    private final Long2ObjectOpenHashMap<ResourceDomain> domainsByController = new Long2ObjectOpenHashMap<>();
    private @Nullable Set<BlockPos> cachedClaimedControllers;
    private final Map<BlockPos, Set<BlockPos>> sharedInputsByController = new HashMap<>();
    private long nextDomainId;
    private long nextGeneration;
    private long topologyRevision;
    private volatile boolean discarded;

    public long topologyRevision() { return topologyRevision; }

    public boolean isDiscarded() { return discarded; }

    public static synchronized StructureClaimRegistry get(ServerLevel level) {
        return REGISTRIES.computeIfAbsent(level, ignored -> new StructureClaimRegistry());
    }

    public static synchronized void discard(ServerLevel level) {
        StructureClaimRegistry registry = REGISTRIES.remove(level);
        if (registry != null) registry.discarded = true;
    }

    public ClaimResult claim(BlockPos controllerPos, List<Claim> requested) {
        BlockPos immutableControllerPos = controllerPos.immutable();
        List<Claim> normalized = List.copyOf(new LinkedHashSet<>(requested));
        for (Claim claim : normalized) {
            Set<BlockPos> owners = ownersByComponent.getOrDefault(claim.componentPos(), Set.of());
            for (BlockPos owner : owners) {
                if (!owner.equals(immutableControllerPos)
                        && (claim.policy() == ComponentClaimPolicy.EXCLUSIVE
                        || claimsByController.get(owner).stream().anyMatch(existing ->
                        existing.componentPos().equals(claim.componentPos())
                                && existing.policy() == ComponentClaimPolicy.EXCLUSIVE))) {
                    return ClaimResult.conflict(claim.componentPos(), owner);
                }
            }
        }

        release(immutableControllerPos);
        claimsByController.put(immutableControllerPos, new LinkedHashSet<>(normalized));
        cachedClaimedControllers = null;
        for (Claim claim : normalized) {
            ownersByComponent.computeIfAbsent(claim.componentPos(), ignored -> new LinkedHashSet<>())
                    .add(immutableControllerPos);
        }
        rebuildDomains();
        return ClaimResult.success();
    }

    public void release(BlockPos controllerPos) {
        Set<Claim> previous = claimsByController.remove(controllerPos);
        if (previous == null) {
            return;
        }
        cachedClaimedControllers = null;
        for (Claim claim : previous) {
            Set<BlockPos> owners = ownersByComponent.get(claim.componentPos());
            if (owners == null) {
                continue;
            }
            owners.remove(controllerPos);
            if (owners.isEmpty()) {
                ownersByComponent.remove(claim.componentPos());
            }
        }
        rebuildDomains();
    }

    public Set<BlockPos> ownersOf(BlockPos componentPos) {
        return Set.copyOf(ownersByComponent.getOrDefault(componentPos, Set.of()));
    }

    /** Actual multiply claimed ports, not every port in the transitive resource domain. */
    public Set<BlockPos> sharedPortsOf(BlockPos controllerPos) {
        return sharedInputsByController.getOrDefault(controllerPos, Set.of());
    }

    public @Nullable ResourceDomain domainFor(BlockPos controllerPos) {
        return domainsByController.get(controllerPos.asLong());
    }

    public long generationFor(BlockPos controllerPos) {
        ResourceDomain domain = domainFor(controllerPos);
        return domain == null ? 0 : domain.generation();
    }

    public Set<BlockPos> claimedControllers() {
        if (cachedClaimedControllers == null) cachedClaimedControllers = Set.copyOf(claimsByController.keySet());
        return cachedClaimedControllers;
    }

    private void rebuildDomains() {
        topologyRevision++;
        Map<Set<BlockPos>, ResourceDomain> existingDomains = new HashMap<>();
        for (ResourceDomain domain : domainsByController.values()) {
            existingDomains.put(domain.controllers(), domain);
        }
        domainsByController.clear();
        Map<BlockPos, Set<BlockPos>> sharedControllersByComponent = new HashMap<>();
        for (Map.Entry<BlockPos, Set<Claim>> entry : claimsByController.entrySet()) {
            for (Claim claim : entry.getValue()) {
                if (claim.policy() == ComponentClaimPolicy.SHARED_SERIALIZED) {
                    sharedControllersByComponent.computeIfAbsent(claim.componentPos(), ignored -> new LinkedHashSet<>())
                            .add(entry.getKey());
                }
            }
        }

        sharedInputsByController.clear();
        sharedControllersByComponent.forEach((position, owners) -> {
            if (owners.size() > 1) for (BlockPos owner : owners) {
                sharedInputsByController.computeIfAbsent(owner, ignored -> new HashSet<>()).add(position);
            }
        });
        sharedInputsByController.replaceAll((ignored, positions) -> Set.copyOf(positions));

        Set<BlockPos> visited = new HashSet<>();
        for (BlockPos controller : claimsByController.keySet()) {
            if (!visited.add(controller)) {
                continue;
            }
            Set<BlockPos> controllers = new LinkedHashSet<>();
            ArrayDeque<BlockPos> pending = new ArrayDeque<>();
            pending.add(controller);
            while (!pending.isEmpty()) {
                BlockPos current = pending.removeFirst();
                controllers.add(current);
                for (Claim claim : claimsByController.get(current)) {
                    if (claim.policy() != ComponentClaimPolicy.SHARED_SERIALIZED) {
                        continue;
                    }
                    for (BlockPos connected : sharedControllersByComponent.get(claim.componentPos())) {
                        if (visited.add(connected)) {
                            pending.addLast(connected);
                        }
                    }
                }
            }
            Set<BlockPos> members = Set.copyOf(controllers);
            ResourceDomain domain = existingDomains.get(members);
            if (domain == null) domain = new ResourceDomain(++nextDomainId, ++nextGeneration, members);
            for (BlockPos member : controllers) {
                domainsByController.put(member.asLong(), domain);
            }
        }
    }

    public record Claim(BlockPos componentPos, ComponentClaimPolicy policy) {
        public Claim {
            componentPos = componentPos.immutable();
        }
    }

    public record Conflict(BlockPos componentPos, BlockPos ownerPos) {
        public Conflict {
            componentPos = componentPos.immutable();
            ownerPos = ownerPos.immutable();
        }
    }

    public record ClaimResult(boolean accepted, @Nullable Conflict conflict) {
        public static ClaimResult success() {
            return new ClaimResult(true, null);
        }

        public static ClaimResult conflict(BlockPos componentPos, BlockPos ownerPos) {
            return new ClaimResult(false, new Conflict(componentPos, ownerPos));
        }
    }

    public record ResourceDomain(long id, long generation, Set<BlockPos> controllers) {
        public ResourceDomain {
            controllers = Set.copyOf(controllers);
        }
    }
}
