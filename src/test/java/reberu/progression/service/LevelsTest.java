package reberu.progression.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LevelsTest {

    private static final Map<Integer, Long> TABLE = Map.ofEntries(Map.entry(1, 0L), Map.entry(2, 100L),
            Map.entry(3, 250L), Map.entry(4, 450L), Map.entry(5, 700L), Map.entry(6, 1_000L), Map.entry(7, 1_350L),
            Map.entry(8, 1_750L), Map.entry(9, 2_200L), Map.entry(10, 2_700L), Map.entry(15, 5_950L),
            Map.entry(20, 10_450L));

    @Test
    @DisplayName("RULE-TEST-14·RULE-LVL-01: 레벨 공식 표의 모든 값")
    void requiredExpMatchesTable() {
        TABLE.forEach((level, exp) -> assertThat(Levels.requiredExp(level)).as("레벨 " + level).isEqualTo(exp));
        assertThatThrownBy(() -> Levels.requiredExp(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("RULE-LVL-02: 누적 EXP 이하인 필요 EXP를 가진 가장 큰 레벨")
    void levelForBoundaries() {
        TABLE.forEach((level, exp) -> {
            assertThat(Levels.levelFor(exp)).as(exp + " EXP").isEqualTo(level);
            if (level > 1) {
                assertThat(Levels.levelFor(exp - 1)).as((exp - 1) + " EXP").isEqualTo(level - 1);
            }
        });
        assertThat(Levels.levelFor(-30)).isOne();
    }

}
