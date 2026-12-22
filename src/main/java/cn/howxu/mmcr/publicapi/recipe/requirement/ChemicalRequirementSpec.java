package cn.howxu.mmcr.publicapi.recipe.requirement;

import java.util.Optional;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.ApiStatus;

/** Library-produced Mekanism chemical requirement. Exactly one of the two IDs is present. */
@ApiStatus.NonExtendable
public interface ChemicalRequirementSpec extends RequirementSpec {
    /** Registry ID for an exact input or any output. */
    Optional<Identifier> chemicalId();

    /** Material tag ID for a tagged input, distinct from the port routing {@link #tags()}. */
    Optional<Identifier> chemicalTagId();

    /** Amount before parallel scaling and probability sampling. */
    long amount();

    /** Output production probability. */
    float chance();

    /** Input consumption probability. */
    float consumeChance();
}
