package fakemodule.exp;

import java.util.Set;
import reberu.core.module.ModuleDefinition;

public class FakeExpModule implements ModuleDefinition {

    public static final String KEY = "fake-exp";

    public static final String SOURCE = "FAKE_EXP";

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public String name() {
        return "가짜 EXP 모듈";
    }

    @Override
    public String description() {
        return "EXP 출처를 하나 가진 모듈";
    }

    @Override
    public Scope scope() {
        return Scope.TEAM;
    }

    @Override
    public Source source() {
        return Source.BUNDLED;
    }

    @Override
    public Set<String> expSources() {
        return Set.of(SOURCE);
    }

}
