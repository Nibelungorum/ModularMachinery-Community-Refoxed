package cn.howxu.mmcr.api.capability.facet;

import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.NativeCapabilityOperation;

import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Provides an optional prefetch reservation for recipe energy inputs.
 *
 * @author howxu <dev@howxu.cn>
 */
public interface RecipeEnergyPrefetchFacet extends CapabilityFacet {
    /**
     * Returns the stable identity used to persist and restore this facet's reservation allocation.
     *
     * <p>The value must remain stable for the same persisted capability endpoint and must be unique
     * among the prefetch facets visible to one controller. Implementations should derive it from a
     * persistent endpoint identity such as a port position or host identity, not from object identity
     * or discovery order.</p>
     *
     * @return a non-blank, stable reservation identity
     * @author howxu <dev@howxu.cn>
     */
    String reservationKey();

    /**
     * Attempts to reserve energy for a recipe input without committing a transaction.
     * An empty result means that the requested amount cannot be prefetched.
     *
     * @param requestedAmount amount requested by the recipe
     * @return a reservation plan when the amount is available
     * @author howxu <dev@howxu.cn>
     */
    Optional<PrefetchPlan> planPrefetch(long requestedAmount);

    /** Amount available for a read-only offer, after earlier requirements in the same offer.
     * Do not reserve, mutate the network, or invoke commit/restore. Unknown endpoints contribute nothing.
     */
    default long previewPrefetch(long requested, long alreadyPlanned) { return 0; }

    /**
     * Restores a reservation when a candidate plan is discarded or rolled back.
     *
     * @param amount amount whose prefetch reservation should be restored
     * @author howxu <dev@howxu.cn>
     */
    void restoreReservation(long amount);

    /** Reattach a saved allocation without rolling back another machine's pending start. */
    default void restoreSavedReservation(Object owner, long amount) { restoreReservation(amount); }

    /**
     * Releases a consumed prefetch reservation after the recipe input is applied.
     *
     * @param amount amount whose prefetch reservation should be released
     * @return amount actually released
     * @author howxu <dev@howxu.cn>
     */
    long releaseReservation(long amount);

    default CapabilityResult consumeReservation(long amount) {
        return CapabilityResult.successful();
    }

    /** Limits ordinary scalar IO to energy not held by a recipe or a tentative start. */
    default long availableForConsumption() { return Long.MAX_VALUE; }

    /**
     * Publishes this runtime owner's committed balance after activation, saved restore, settlement,
     * or release. Activation/restore also visits unused endpoints with a zero balance, so they can
     * withdraw obsolete search demand. A positive balance supplies a server-thread cancellation
     * callback for inventory replacement; zero removes that owner's association.
     */
    default void onRecipeReservationChanged(Object owner, long remaining, Runnable cancelOwner) { }

    /** Hints at one subsequent batch; zero withdraws this owner's speculative demand. */
    default void onRecipeContinuationRequested(Object owner, long amount) { }

    default void onRecipeSearchStarted(Object owner) { }

    default void onRecipeSearchCandidate(Object owner, boolean eligible) { }

    default void onRecipeSearchFinished(Object owner, boolean found) {
        if (!found) onRecipeContinuationRequested(owner, 0L);
    }

    default void onRecipeSearchFinished(Object owner, boolean found, boolean patternRequest) {
        onRecipeSearchFinished(owner, found);
    }

    default void onPatternPrefetchCancelled() { }

    default void onPatternPrefetchCancelled(Object owner) { onPatternPrefetchCancelled(); }

    /**
     * A positive prefetched amount and its native operation. The optional ownership observation
     * reports this plan's acquired reservation, before external notifications; -1 means unknown.
     *
     * @param amount prefetched amount
     * @param operation operation that applies the prefetch
     * @author howxu <dev@howxu.cn>
     */
    record PrefetchPlan(long amount, CapabilityOperation operation) {
        /** Attaches a read-only per-plan proof without changing the original record components. */
        public PrefetchPlan(long amount, CapabilityOperation operation, LongSupplier committedAmount) {
            this(amount, new OwnershipOperation(operation, committedAmount));
        }

        public PrefetchPlan {
            if (amount <= 0L) throw new IllegalArgumentException("amount must be positive");
            Objects.requireNonNull(operation, "operation");
        }

        public LongSupplier committedAmount() {
            return operation instanceof OwnershipOperation owned ? owned.proof() : () -> -1L;
        }

        /** Delegates the real native command; the proof has no write or rollback authority.
         * @author howxu <dev@howxu.cn>
         */
        private record OwnershipOperation(CapabilityOperation delegate, LongSupplier proof) implements NativeCapabilityOperation {
            private OwnershipOperation {
                Objects.requireNonNull(delegate, "operation");
                Objects.requireNonNull(proof, "committedAmount");
            }

            @Override public CapabilityResult commit() { return delegate.commit(); }
        }
    }
}
