package reberu.attendance.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import reberu.attendance.entity.Attendance;

public interface AttendanceRepository extends Repository<Attendance, UUID> {

    Attendance saveAndFlush(Attendance attendance);

    boolean existsByTeamIdAndAccountIdAndWorkday(UUID teamId, UUID accountId, LocalDate workday);

    List<Attendance> findByTeamIdAndAccountIdAndWorkdayBetweenOrderByWorkday(UUID teamId, UUID accountId,
            LocalDate from, LocalDate to);

    @Query("select distinct a.accountId from Attendance a where a.teamId = :teamId and a.workday >= :from"
            + " order by a.accountId")
    List<UUID> findAccountIdsSince(UUID teamId, LocalDate from);

    Optional<Attendance> findFirstByTeamIdAndAccountIdOrderByWorkdayAsc(UUID teamId, UUID accountId);

    Optional<Attendance> findFirstByTeamIdAndAccountIdOrderByWorkdayDesc(UUID teamId, UUID accountId);

}
