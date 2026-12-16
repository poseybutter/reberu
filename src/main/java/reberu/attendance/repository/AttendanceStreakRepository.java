package reberu.attendance.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import reberu.attendance.entity.AttendanceStreak;

public interface AttendanceStreakRepository extends Repository<AttendanceStreak, UUID> {

    AttendanceStreak saveAndFlush(AttendanceStreak streak);

    void delete(AttendanceStreak streak);

    Optional<AttendanceStreak> findByTeamIdAndAccountId(UUID teamId, UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceStreak s where s.teamId = :teamId and s.accountId = :accountId")
    Optional<AttendanceStreak> findForUpdate(UUID teamId, UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceStreak s where s.teamId = :teamId and s.lastWorkday >= :from order by s.accountId")
    List<AttendanceStreak> findForUpdateSince(UUID teamId, LocalDate from);

}
