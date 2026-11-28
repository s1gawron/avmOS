package avmos.cpu;

/** Is told about every instruction the CPU is about to execute (for --trace). */
@FunctionalInterface
public interface Tracer {

    /**
     * @param address where the instruction starts
     * @param text    the instruction as the assembler would write it, for example {@code movi r1, $3}
     */
    void instruction(CpuContext ctx, int address, String text);
}
