package reberu.core.calendar.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import reberu.core.calendar.entity.OrgHoliday;

public interface OrgHolidayRepository extends JpaRepository<OrgHoliday, UUID> {

    List<OrgHoliday> findByOrgIdAndDayBetweenOrderByDay(UUID orgId, LocalDate from, LocalDate to);

    boolean existsByOrgIdAndDay(UUID orgId, LocalDate day);

    long countByOrgIdAndDayBetween(UUID orgId, LocalDate from, LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from OrgHoliday h where h.orgId = :orgId and h.id = :holidayId")
    Optional<OrgHoliday> findForUpdate(UUID orgId, UUID holidayId);

}
