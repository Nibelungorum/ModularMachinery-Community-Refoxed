package cn.howxu.mmcr.publicapi.recipe.requirement;

import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.ApiStatus;

/** Library-produced Mekanism chemical requirement. Exactly one of the two IDs is present. */
@ApiStatus.NonExtendable
public interface ChemicalRequirementSpec extends RequirementSpec {
    /** Registry ID for an exact input or any output. */
    Optional<ResourceLocation> chemicalId();

    /** Material tag ID for a tagged input, distinct from the port routing {@link #tags()}. */
    Optional<ResourceLocation> chemicalTagId();

    /** Amount before parallel scaling and probability sampling. */
    long amount();

    /** Output production probability. */
    float chance();

    /** Input consumption probability. */
    float consumeChance();
}
