package reberu.core.calendar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import reberu.TestcontainersConfiguration;
import reberu.core.calendar.Workdays;
import reberu.core.calendar.entity.OrgHoliday;
import reberu.core.calendar.repository.OrgHolidayRepository;
import reberu.core.support.ReberuException;
import reberu.core.tenancy.OrgTimeZones;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WorkdaysTest {

    private static final UUID SEOUL_ORG = UUID.fromString("00000000-0000-7000-8000-0000000c0001");
    private static final UUID LA_ORG = UUID.fromString("00000000-0000-7000-8000-0000000c0002");
    private static final OrgTimeZones ZONES = orgId -> Optional.ofNullable(Map.of(
            SEOUL_ORG, ZoneId.of("Asia/Seoul"), LA_ORG, ZoneId.of("America/Los_Angeles")).get(orgId));

    @Autowired
    OrgHolidayRepository holidays;

    @Autowired
    Workdays workdays;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM org_holiday").update();
    }

    @Test
    @DisplayName("RULE-WD-01: 월~금은 근무일, 토·일과 그 조직의 휴일은 근무일 아님, 다른 조직 휴일은 상관없음")
    void weekdaysWithoutHolidaysAreWorkdays() {
        holiday(SEOUL_ORG, LocalDate.of(2027, 3, 3));

        assertThat(workdays.isWorkday(SEOUL_ORG, LocalDate.of(2027, 3, 1))).isTrue();
        assertThat(workdays.isWorkday(SEOUL_ORG, LocalDate.of(2027, 3, 5))).isTrue();
        assertThat(workdays.isWorkday(SEOUL_ORG, LocalDate.of(2027, 3, 6))).isFalse();
        assertThat(workdays.isWorkday(SEOUL_ORG, LocalDate.of(2027, 3, 7))).isFalse();
        assertThat(workdays.isWorkday(SEOUL_ORG, LocalDate.of(2027, 3, 3))).isFalse();
        assertThat(workdays.isWorkday(LA_ORG, LocalDate.of(2027, 3, 3))).isTrue();
    }

    @Test
    @DisplayName("근무일 목록: 양 끝 포함, 주말·휴일 빼고 날짜순, 시작이 끝보다 뒤면 빈 목록")
    void listsWorkdaysBetween() {
        holiday(SEOUL_ORG, LocalDate.of(2027, 3, 3));
        holiday(SEOUL_ORG, LocalDate.of(2027, 3, 6));

        assertThat(workdays.workdaysBetween(SEOUL_ORG, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 8)))
                .containsExactly(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2), LocalDate.of(2027, 3, 4),
                        LocalDate.of(2027, 3, 5), LocalDate.of(2027, 3, 8));
        assertThat(workdays.workdaysBetween(SEOUL_ORG, LocalDate.of(2027, 3, 8), LocalDate.of(2027, 3, 1)))
                .isEmpty();
    }

    @Test
    @DisplayName("RULE-COM-02: 오늘은 조직 시간대의 달력 날짜, 자정 직전·직후는 다른 날, 같은 순간도 조직마다 다른 날")
    void todayFollowsOrgTimeZone() {
        Instant beforeSeoulMidnight = Instant.parse("2027-03-01T14:59:59Z");
        Instant afterSeoulMidnight = Instant.parse("2027-03-01T15:00:00Z");

        assertThat(at(beforeSeoulMidnight).today(SEOUL_ORG)).isEqualTo(LocalDate.of(2027, 3, 1));
        assertThat(at(afterSeoulMidnight).today(SEOUL_ORG)).isEqualTo(LocalDate.of(2027, 3, 2));
        assertThat(at(afterSeoulMidnight).today(LA_ORG)).isEqualTo(LocalDate.of(2027, 3, 1));
        assertThat(at(Instant.parse("2027-03-02T07:59:59Z")).today(LA_ORG)).isEqualTo(LocalDate.of(2027, 3, 1));
        assertThat(at(Instant.parse("2027-03-02T08:00:00Z")).today(LA_ORG)).isEqualTo(LocalDate.of(2027, 3, 2));
        assertThatThrownBy(() -> at(afterSeoulMidnight).today(UUID.randomUUID()))
                .isInstanceOf(ReberuException.class);
    }

    private Workdays at(Instant instant) {
        return new HolidayWorkdays(ZONES, holidays, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private void holiday(UUID orgId, LocalDate day) {
        holidays.saveAndFlush(OrgHoliday.create(UUID.randomUUID(), orgId, day, "쉬는 날", null, Instant.now()));
    }

}
