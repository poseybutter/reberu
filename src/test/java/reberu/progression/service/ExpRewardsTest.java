package reberu.progression.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reberu.core.module.ModuleStates;

class ExpRewardsTest {

    @Test
    @DisplayName("ARCH-MOD-01·V6: 모듈이 고정 기능 EXP 출처를 등록하면 시작 실패, 출처마다 사유")
    void rejectsModuleClaimingFixedSource() {
        ModuleStates states = new Owners(Map.of(ExpRewards.TASK_DONE, "fake-ext", ExpRewards.ATTENDANCE, "other-ext"));

        assertThatThrownBy(() -> new ProgressionConfiguration().expRewards(null, states))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ARCH-MOD-01")
                .hasMessageContaining("TASK_DONE ← fake-ext")
                .hasMessageContaining("ATTENDANCE ← other-ext");
    }

    @Test
    @DisplayName("고정 기능 출처를 등록한 모듈이 없으면 정상 생성, 고정 출처 네 개 모두 확인")
    void acceptsWhenNoModuleClaimsFixedSource() {
        ModuleStates states = new Owners(Map.of("FAKE_EXP", "fake-exp"));

        assertThat(new ProgressionConfiguration().expRewards(null, states)).isNotNull();
        ExpRewards.FIXED_SOURCES.forEach(source -> assertThatThrownBy(
                () -> ExpRewards.requireUnclaimedFixedSources(new Owners(Map.of(source, "fake-ext"))))
                .as(source)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(source + " ← fake-ext"));
        assertThat(ExpRewards.FIXED_SOURCES).containsExactlyInAnyOrder(ExpRewards.ATTENDANCE,
                ExpRewards.STREAK_BONUS, ExpRewards.TASK_DONE, ExpRewards.TODO_DONE);
    }

    private record Owners(Map<String, String> owners) implements ModuleStates {

        @Override
        public void enableForNewTeam(UUID orgId, UUID teamId, List<String> jobTypeModules, UUID actorId,
                Instant at) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> enabledTeamModules(UUID teamId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<String> expSourceOwner(String source) {
            return Optional.ofNullable(owners.get(source));
        }

    }

}
