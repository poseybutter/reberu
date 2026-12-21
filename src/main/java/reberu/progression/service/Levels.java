package reberu.progression.service;

final class Levels {

    private Levels() {
    }

    static long requiredExp(int level) {
        if (level < 1) {
            throw new IllegalArgumentException("레벨은 1 이상");
        }
        return 25L * (level - 1) * (level + 2);
    }

    static int levelFor(long totalExp) {
        int level = 1;
        while (requiredExp(level + 1) <= totalExp) {
            level++;
        }
        return level;
    }

}
