package reberu.attendance.repository;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.attendance.entity.OffdayVisit;

public interface OffdayVisitRepository extends Repository<OffdayVisit, UUID> {

    OffdayVisit saveAndFlush(OffdayVisit visit);

    boolean existsByTeamIdAndAccountIdAndDay(UUID teamId, UUID accountId, LocalDate day);

}
