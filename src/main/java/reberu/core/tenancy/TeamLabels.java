package reberu.core.tenancy;

import java.util.List;
import java.util.UUID;

public interface TeamLabels {

    List<Label> labels(UUID teamId);

    record Label(UUID id, String name, boolean hidden) {
    }

}
