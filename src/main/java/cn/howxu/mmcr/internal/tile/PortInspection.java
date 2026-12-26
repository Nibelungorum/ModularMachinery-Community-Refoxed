package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalViewFacet;
import cn.howxu.mmcr.api.compat.mekanism.HeatViewFacet;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.runtime.HeatState;
import cn.howxu.mmcr.publicapi.runtime.MachineIoSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineIoSnapshot.Total;
import cn.howxu.mmcr.publicapi.runtime.MachinePortSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineStorageSnapshot;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.util.SaturatingLong;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jetbrains.annotations.Nullable;

/** One capture only: never retain a storage or a resource across calls. */
final class PortInspection {
    private record Address(IoDirection direction, Object slot) {}
    private record Group(IoDirection direction, Identifier type, @Nullable Identifier resource) {}
    private final IdentityHashMap<Object, Set<Address>> seen = new IdentityHashMap<>();
    private final List<MachinePortSnapshot> ports = new ArrayList<>();

    static List<MachinePortSnapshot> read(ServerLevel level, MachineControllerBlockEntity controller) {
        var structure = controller.currentStructureSnapshot();
        if (!structure.formed() || !structure.structureAreaLoaded()) return List.of();
        var capture = new PortInspection();
        var components = controller.componentRuntime();
        var capabilities = components.capabilities();
        for (int i = 0; i < capabilities.size(); i++) {
            var capability = capabilities.get(i);
            var pos = components.capabilityPosition(i);
            for (var io : capability.view().directions().values()) {
                var direction = io == IOType.INPUT ? IoDirection.INPUT : IoDirection.OUTPUT;
                try {
                    if (level.hasChunkAt(pos) && capture.collect(pos, capability, direction)) continue;
                } catch (RuntimeException unavailable) {
                    // A provider may become unreadable before the next structure update.
                }
                capture.ports.add(new MachinePortSnapshot(pos, direction, capability.type().id(), capability.view().tags(),
                        "", false, List.of(), null));
            }
        }
        return List.copyOf(capture.ports);
    }

    private boolean collect(BlockPos pos, MachineCapability capability, IoDirection direction) {
        var type = capability.type();
        var tags = capability.view().tags();
        var storage = CapabilityFactories.resourceStorage(capability);
        if (storage != null) {
            var chemical = capability.facet(ChemicalViewFacet.class).orElse(null);
            String unit;
            if (storage.resourceType() == ItemResource.class) unit = "item";
            else if (storage.resourceType() == FluidResource.class || chemical != null) unit = "mB";
            else return false;
            var slots = slots(storage, direction, chemical);
            if (!slots.isEmpty() || storage.size() == 0) {
                ports.add(new MachinePortSnapshot(pos, direction, type.id(), tags, unit, true, slots, null));
            }
            return true;
        }
        if (type.equals(BuiltinCapabilityDefinitions.ENERGY_TYPE)) {
            var energy = CapabilityFactories.valueStorage(capability, LongValueStorage.class);
            if (energy == null) return false;
            var slot = new MachineStorageSnapshot(0, null, energy.amount(), energy.capacity());
            if (seen.computeIfAbsent(energy, ignored -> new HashSet<>()).add(new Address(direction, 0))) {
                ports.add(new MachinePortSnapshot(pos, direction, type.id(), tags, "FE", true, List.of(slot), null));
            }
            return true;
        }
        var heat = capability.facet(HeatViewFacet.class).orElse(null);
        if (heat == null) return false;
        var state = new HeatState(heat.heat(), heat.temperature(), heat.heatCapacity());
        if (seen.computeIfAbsent(heat, ignored -> new HashSet<>()).add(new Address(direction, 0))) {
            ports.add(new MachinePortSnapshot(pos, direction, type.id(), tags, "J", true, List.of(), state));
        }
        return true;
    }

    private List<MachineStorageSnapshot> slots(ResourceStorage<?> storage, IoDirection direction,
                                               @Nullable ChemicalViewFacet chemical) {
        var known = seen.computeIfAbsent(storage.reservationIdentity(), ignored -> new HashSet<>());
        var pending = new HashSet<Address>();
        var slots = new ArrayList<MachineStorageSnapshot>();
        int size = storage.size();
        for (int i = 0; i < size; i++) {
            var address = new Address(direction, storage.reservationSlot(i));
            if (known.contains(address) || !pending.add(address)) continue;
            var resource = storage.resource(i);
            Identifier id = null;
            if (resource instanceof ItemResource item && !item.isEmpty()) id = Identifier.parse(item.typeHolder().getRegisteredName());
            else if (resource instanceof FluidResource fluid && !fluid.isEmpty()) id = Identifier.parse(fluid.typeHolder().getRegisteredName());
            else if (chemical != null) id = chemical.chemicalId().orElse(null);
            long capacity = storage.capacityResource(i, resource);
            slots.add(new MachineStorageSnapshot(i, id, storage.amount(i), capacity < 0 ? null : capacity));
        }
        known.addAll(pending);
        return slots;
    }

    static MachineIoSnapshot summarize(List<MachinePortSnapshot> ports) {
        var totals = new LinkedHashMap<Group, Total>();
        var heat = new ArrayList<MachinePortSnapshot>();
        boolean complete = true;
        for (var port : ports) {
            if (!port.readable()) complete = false;
            if (port.heat() != null) heat.add(port);
            for (var slot : port.storages()) {
                var key = new Group(port.direction(), port.type(), slot.resourceId());
                var previous = totals.get(key);
                long amount = slot.amount();
                Long capacity = slot.capacity();
                if (previous != null) {
                    amount = SaturatingLong.add(previous.amount(), amount);
                    capacity = previous.capacity() == null || capacity == null ? null : SaturatingLong.add(previous.capacity(), capacity);
                }
                totals.put(key, new Total(key.direction(), key.type(), key.resource(), port.unit(), amount, capacity));
            }
        }
        return new MachineIoSnapshot(List.copyOf(totals.values()), heat, complete);
    }
}
