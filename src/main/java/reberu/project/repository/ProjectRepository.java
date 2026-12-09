package reberu.project.repository;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import reberu.project.entity.Project;

public interface ProjectRepository extends Repository<Project, UUID> {

    Project saveAndFlush(Project project);

    Optional<Project> findByTeamIdAndId(UUID teamId, UUID id);

    List<Project> findByTeamIdAndIdIn(UUID teamId, Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Project p where p.teamId = :teamId and p.id = :projectId")
    Optional<Project> findForUpdate(UUID teamId, UUID projectId);

}
