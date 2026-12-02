package cn.howxu.mmcr.internal.diagnostic;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
class FactorySearchTraceTest {
    @Test
    void preparationIsNotInheritedByWorkersOrRetainedBetweenControllers() {
        var trace = new FactorySearchTrace(null, null, "bulk");
        trace.enterPreparation();
        try {
            assertSame(trace, FactorySearchTrace.preparing());
            assertNull(CompletableFuture.supplyAsync(FactorySearchTrace::preparing).join());
        } finally {
            trace.leavePreparation();
        }
        assertNull(FactorySearchTrace.preparing());
    }

    @Test
    void limitsDistinctKeysWithoutLosingLargeStacksOrFurtherOccurrencesOfKnownItems() {
        var input = new FactorySearchTrace.Inventory(32);
        for (int i = 0; i < 17; i++) input.slot(ResourceLocation.parse("test:item_" + i), 100_000);
        input.slot(ResourceLocation.parse("test:item_0"), 100_000);
        assertTrue(input.truncated);
        assertFalse(input.items.containsKey(ResourceLocation.parse("test:item_16")));
        assertEquals(200_000L, input.items.get(ResourceLocation.parse("test:item_0")));
        assertEquals(1_800_000L, input.total);
    }
}
