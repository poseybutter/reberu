package reberu.project.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.project.entity.ProjectFieldValue;

public interface ProjectFieldValueRepository extends Repository<ProjectFieldValue, UUID> {

    <S extends ProjectFieldValue> List<S> saveAll(Iterable<S> values);

    void deleteAll(Iterable<? extends ProjectFieldValue> values);

    void flush();

    List<ProjectFieldValue> findByTeamIdAndProjectId(UUID teamId, UUID projectId);

}
