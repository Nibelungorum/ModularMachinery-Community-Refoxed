package cn.howxu.mmcr;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;

/** Native GameTest sequence that releases this scenario's registry, network or observer on assertion failure.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipeGameTestSequence {
    private final GameTestHelper helper;
    private final GameTestSequence sequence;
    private final Runnable cleanup;
    private boolean closed;

    public RecipeGameTestSequence(GameTestHelper helper) { this(helper, () -> {}); }

    public RecipeGameTestSequence(GameTestHelper helper, Runnable cleanup) {
        this.helper = helper;
        this.sequence = helper.startSequence();
        this.cleanup = cleanup;
    }

    /** Wait for an observable worker result; the GameTest's own deadline still bounds the wait. */
    public void until(Runnable assertion) { sequence.thenWaitUntil(assertion); }

    public void after(int ticks, Runnable step) {
        sequence.thenExecuteAfter(ticks, () -> {
            if (closed) return;
            try { step.run(); }
            catch (RuntimeException | AssertionError failure) {
                close();
                MMCR.LOG.error("Recipe GameTest failed", failure);
                helper.fail(failure.toString());
            }
        });
    }

    public void succeed() { close(); helper.succeed(); }

    private void close() {
        if (!closed) { closed = true; cleanup.run(); }
    }
}
