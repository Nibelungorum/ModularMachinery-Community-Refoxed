package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.EnergyStorageFacet;
import cn.howxu.mmcr.api.capability.facet.FluidHandlerFacet;
import cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet;
import cn.howxu.mmcr.api.compat.ars_nouveau.SourceViewFacet;
import cn.howxu.mmcr.api.compat.botania.ManaViewFacet;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalViewFacet;
import cn.howxu.mmcr.api.compat.mekanism.HeatViewFacet;
import cn.howxu.mmcr.api.compat.pneumaticcraft.PneumaticAirFacet;
import cn.howxu.mmcr.internal.capability.NativeStackSync;
import cn.howxu.mmcr.internal.storage.LongEnergyHandler;
import cn.howxu.mmcr.internal.storage.SlotAmounts;
import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.runtime.HeatState;
import cn.howxu.mmcr.publicapi.runtime.MachineIoSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineIoSnapshot.Total;
import cn.howxu.mmcr.publicapi.runtime.MachinePortSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineStorageSnapshot;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.util.SaturatingLong;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/** One capture only: never retain a handler or a stack across calls. */
final class PortInspection {
    private record Group(IoDirection direction, ResourceLocation type, @Nullable ResourceLocation resource) {}
    private record Reading(Object identity, String unit, List<MachineStorageSnapshot> slots, @Nullable HeatState heat) {}

    static List<MachinePortSnapshot> read(ServerLevel level, MachineControllerBlockEntity controller) {
        var structure = controller.currentStructureSnapshot();
        if (!structure.formed() || !structure.structureAreaLoaded()) return List.of();
        var seen = new IdentityHashMap<Object, EnumSet<IoDirection>>();
        var ports = new ArrayList<MachinePortSnapshot>();
        var components = controller.componentRuntime();
        var capabilities = components.capabilities();
        for (int i = 0; i < capabilities.size(); i++) {
            var capability = capabilities.get(i);
            BlockPos pos = components.capabilityPosition(i);
            Reading reading = null;
            try {
                if (level.hasChunkAt(pos)) reading = collect(capability);
            } catch (RuntimeException unavailable) {
                // A provider may become unreadable before the next structure update.
            }
            for (var io : capability.view().directions().values()) {
                var direction = io == IOType.INPUT ? IoDirection.INPUT : IoDirection.OUTPUT;
                if (reading != null && !seen.computeIfAbsent(reading.identity(), ignored -> EnumSet.noneOf(IoDirection.class))
                        .add(direction)) continue;
                ports.add(new MachinePortSnapshot(pos, direction, capability.type().id(), capability.view().tags(),
                        reading == null ? "" : reading.unit(), reading != null, reading == null ? List.of() : reading.slots(),
                        reading == null ? null : reading.heat()));
            }
        }
        return List.copyOf(ports);
    }

    private static @Nullable Reading collect(MachineCapability capability) {
        var items = capability.facet(ItemHandlerFacet.class).orElse(null);
        if (items != null) {
            var handler = items.itemHandler();
            var slots = new ArrayList<MachineStorageSnapshot>();
            for (int i = 0; i < handler.getSlots(); i++) {
                var stack = handler.getStackInSlot(i);
                long amount = handler instanceof SlotAmounts s ? s.amount(i)
                        : handler instanceof NativeStackSync.Item s ? s.amount(i) : stack.getCount();
                long capacity = handler instanceof SlotAmounts s ? s.capacity(i)
                        : handler instanceof NativeStackSync.Item s ? s.capacity(i) : handler.getSlotLimit(i);
                slots.add(new MachineStorageSnapshot(i, stack.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        amount, capacity < 0 ? null : capacity));
            }
            return new Reading(handler, "item", slots, null);
        }
        var fluids = capability.facet(FluidHandlerFacet.class).orElse(null);
        if (fluids != null) {
            var handler = fluids.fluidHandler();
            var slots = new ArrayList<MachineStorageSnapshot>();
            for (int i = 0; i < handler.getTanks(); i++) {
                var stack = handler.getFluidInTank(i);
                long amount = handler instanceof SlotAmounts s ? s.amount(i)
                        : handler instanceof NativeStackSync.Fluid s ? s.amount(i) : stack.getAmount();
                long capacity = handler instanceof SlotAmounts s ? s.capacity(i)
                        : handler instanceof NativeStackSync.Fluid s ? s.capacity(i) : handler.getTankCapacity(i);
                slots.add(new MachineStorageSnapshot(i, stack.isEmpty() ? null : BuiltInRegistries.FLUID.getKey(stack.getFluid()),
                        amount, capacity < 0 ? null : capacity));
            }
            return new Reading(handler, "mB", slots, null);
        }
        var energy = capability.facet(EnergyStorageFacet.class).orElse(null);
        if (energy != null) {
            var handler = energy.energyStorage();
            long amount = handler instanceof LongEnergyHandler s ? s.getAmountAsLong() : handler.getEnergyStored();
            long capacity = handler instanceof LongEnergyHandler s ? s.getCapacityAsLong() : handler.getMaxEnergyStored();
            return scalar(handler, "FE", amount, capacity);
        }
        var chemical = capability.facet(ChemicalViewFacet.class).orElse(null);
        if (chemical != null) {
            var planning = capability.facet(AsyncPlanningFacet.class).orElse(null);
            var slots = new ArrayList<MachineStorageSnapshot>();
            if (planning != null && planning.captureSnapshot() instanceof AsyncCapabilitySnapshot.Resource tanks) {
                for (var tank : tanks.slots()) {
                    slots.add(new MachineStorageSnapshot(slots.size(), tank.resource().isEmpty() ? null : tank.resource().get().resourceId(),
                            tank.amount(), tank.capacity()));
                }
                return new Reading(planning.planningIdentity(), "mB", slots, null);
            }
            for (var entry : chemical.contents()) slots.add(new MachineStorageSnapshot(slots.size(), entry.id(), entry.amount(), null));
            return new Reading(chemical.queryIdentity(), "mB", slots, null);
        }
        var heat = capability.facet(HeatViewFacet.class).orElse(null);
        if (heat != null) return new Reading(heat, "J", List.of(), new HeatState(heat.heat(), heat.temperature(), heat.heatCapacity()));
        var mana = capability.facet(ManaViewFacet.class).orElse(null);
        if (mana != null) return scalar(mana, "mana", mana.amount(), mana.capacity());
        var source = capability.facet(SourceViewFacet.class).orElse(null);
        if (source != null) return scalar(source, "source", source.amount(), source.capacity());
        var air = capability.facet(PneumaticAirFacet.class).orElse(null);
        if (air == null) return null;
        var state = air.state();
        return scalar(air.queryIdentity(), "mL", state.air(), (long) Math.floor((double) state.dangerPressure() * state.volume()));
    }

    private static Reading scalar(Object identity, String unit, long amount, long capacity) {
        return new Reading(identity, unit, List.of(new MachineStorageSnapshot(0, null, amount, capacity < 0 ? null : capacity)), null);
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
