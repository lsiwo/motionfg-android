/**
 * Compiler-target fixture: Java 8 class files need a synthetic access helper
 * for a nested class calling its outer class private constructor. JVM 11
 * nestmates encode that access directly and do not emit the extra $1 class.
 */
final class CompilerNestmateFixture {
    private CompilerNestmateFixture(int value) { }

    static final class Nested {
        static CompilerNestmateFixture create(int value) {
            return new CompilerNestmateFixture(value);
        }
    }
}
