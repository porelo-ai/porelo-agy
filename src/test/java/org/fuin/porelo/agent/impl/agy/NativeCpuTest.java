package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Tests for {@link NativeCpuCheck}'s reading of native-image's CPU requirement. */
class NativeCpuTest {

    @Test
    void acceptsABinaryThatNeedsOnlyTheBaseline() {

        assertThat(
                        NativeCpuCheck.cpuProblems(
                                "... required by the image: [CX8, CMOV, FXSR, MMX, SSE, SSE2]. Please rebuild ..."))
                .isEmpty();
    }

    @Test
    void refusesABinaryThatNeedsX8664V2() {

        // The exact set, not "no v3": a v2-only binary still fails on a CPU without SSE4.2 or
        // POPCNT.
        assertThat(
                        NativeCpuCheck.cpuProblems(
                                "required by the image: [CX8, CMOV, FXSR, MMX, SSE, SSE2, SSE3, SSSE3, SSE4_1, SSE4_2, POPCNT]"))
                .hasSize(5)
                .anySatisfy(problem -> assertThat(problem).contains("POPCNT"));
    }
}
