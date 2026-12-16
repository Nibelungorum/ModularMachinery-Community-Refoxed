package cn.howxu.mmcr.internal.registration;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.definition.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.MachineBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineStructureBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineStructureDefinition;
import cn.howxu.mmcr.api.machine.definition.PatternDefinition;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One registration pass compiles a structure's pattern once, not once for the machine registration
 * and again for the structure declaration. The rows themselves stay untouched and readable.
 *
 * @author LEN1433223
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class StructureCompileSharingTest {
    @BeforeAll
    static void bootstrapMinecraft() throws Exception { TestBootstrap.bootstrap(); }

    @Test
    void machine_registration_and_structure_declaration_share_the_same_compiled_array() {
        var machineId = MMCR.id("compile_sharing_machine");
        var definition = MachineBuilder.machine(machineId).build();
        MachineStructureDefinition structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("SFS")
                        .where('S', BlockPredicate.block(Blocks.STONE))
                        .where('F', BlockPredicate.block(Blocks.FURNACE))
                        .controller('F')))
                .build(machineId);
        PatternDefinition script = structure.stages().getFirst().pattern();
        List<List<String>> originalRows = List.copyOf(script.layers());

        Map<PatternDefinition, BlockArray> compiled = new IdentityHashMap<>();
        var registration = MachineDefinitionConverter.toStartupRegistration(definition, structure, compiled);
        var converted = MachineDefinitionConverter.toStructureDefinition(structure, compiled);

        assertThat(compiled).hasSize(1);
        assertThat(registration.pattern()).isSameAs(converted.declarations().getFirst().pattern());
        assertThat(registration.pattern()).isEqualTo(MachineDefinitionConverter.toBlockArray(script));

        // No release: the pattern still exposes its script rows, unchanged, after conversion.
        assertThat(script.layers()).isEqualTo(originalRows);
        assertThat(script.layers().getFirst()).containsExactly("SFS");
    }

    @Test
    void without_a_shared_pass_each_conversion_still_produces_its_own_array() {
        var machineId = MMCR.id("compile_sharing_control");
        var definition = MachineBuilder.machine(machineId).build();
        MachineStructureDefinition structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("F")
                        .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F')))
                .build(machineId);

        var registration = MachineDefinitionConverter.toStartupRegistration(definition, structure);
        var converted = MachineDefinitionConverter.toStructureDefinition(structure);

        assertThat(registration.pattern()).isNotSameAs(converted.declarations().getFirst().pattern());
        assertThat(registration.pattern()).isEqualTo(converted.declarations().getFirst().pattern());
    }
}
