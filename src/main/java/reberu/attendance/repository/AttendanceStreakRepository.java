package reberu.attendance.repository;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.attendance.entity.AttendanceStreak;

public interface AttendanceStreakRepository extends Repository<AttendanceStreak, UUID> {

    AttendanceStreak saveAndFlush(AttendanceStreak streak);

    Optional<AttendanceStreak> findByTeamIdAndAccountId(UUID teamId, UUID accountId);

}
