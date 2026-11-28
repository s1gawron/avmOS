# Abstract Virtual Machine Operating System

### This project was inspired by [Scott Hanselman TinyOS](https://github.com/shanselman/TinyOS) final project for Operating Systems classes.

For this project I got the idea by looking at GitHub profiles of people I follow. Looking at TinyOS by Scott I thought it would be cool, interesting and very useful to learn how operating systems work.

This project should allow me to better understand the software that I am writing. The work I will be doing here will not be a copy-paste of Scott's project, but I will try to get as much knowledge about operating systems as I can.
I will start my research in [Gynvael's book "Zrozumieć programowanie"](https://github.com/gynvael) (unluckily this book is only in Polish) in which he describes a lot of interesting Computer Science related topics and then move on to other sources where I can grab some knowledge.

The requirements for this project are either in this repository [Scotts_OriginalAssignment.md](Scotts_OriginalAssignment.md) as a backup or in Scott's TinyOS repository.

What each step of the project teaches about how computers work is in [LearningNotes.md](LearningNotes.md).

### What avmOS can do

avmOS is both the machine and its operating system: it assembles text programs into machine code and runs them on a simulated 32-bit CPU (10 registers, stack pointer `r10`, flags SF and ZF, instruction pointer `eip`). All 36 opcodes of the assignment are implemented.

**Base feature set**

- Priority scheduling: 32 priorities, round-robin within a priority, a time quantum of 10 clock cycles, `SetPriority`.
- An idle process (`idle.txt`, pid 0, quantum of 5 cycles) that runs only when nobody else can.
- `Sleep` (0 = forever) with a timer that wakes processes up.
- 10 locks with wait queues and **priority inheritance** (against priority inversion).
- `TerminateProcess`, and full cleanup when a process ends: its memory, its PCB and its locks.
- Every process ends with the counts of clock cycles, context switches and page faults.
- When nothing can ever run again (everyone sleeps forever, or a deadlock on locks or events), the OS says who waits for what and halts.

**Extended feature set**

- A heap per process: `Alloc`, `FreeMemory`, `MemoryClear`.
- Virtual memory: a two-level page table per process, frames of `--page-size` bytes, demand paging with a swap file per process, page replacement by clock (second chance) or FIFO.
- 10 shared memory regions (`MapSharedMem`) and 10 events (`SignalEvent`, `WaitEvent`) for processes that work together.

### How to run this project?

Requires JDK 25 and Maven. Build (compiles, runs all tests and produces `target/avmOS.jar`):

```
mvn package
```

If your default JDK is an older one, point Maven to JDK 25, for example on macOS: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn package`.

Run:

```
java -jar target/avmOS.jar [options] <memory bytes> <program1.txt> <program2.txt> ...
```

`<memory bytes>` is the memory for all programs together. A program needs its code plus 4096 bytes of data and 4096 bytes of stack, but with virtual memory it also runs in less memory than that.

| Option | What it does |
| --- | --- |
| `--dump` | Show the machine code of each program (offset, bytes, instruction) and stop. |
| `--max-cycles N` | Stop after N clock cycles (for programs that never end, like `idle.txt`). |
| `--trace` | Show every instruction and every decision of the OS: who runs, sleeps, waits, wakes, page faults. |
| `--memory-map` | Show which frames each process gets, the heap blocks, the shared regions and the swap traffic. |
| `--page-size N` | Bytes per page: a power of two from 4 to 65536 (default 4). |
| `--page-replacement fifo\|clock` | How a page is chosen to leave memory (default `clock`). |
| `--no-priority-inheritance` | Switch priority inheritance off, to see the priority inversion it prevents. |

Some things to try (`S=src/main/resources/sample_programs`, `T=src/test/resources/programs`):

```
java -jar target/avmOS.jar 65536 $S/scott01.txt $S/scott06.txt           # two processes take turns
java -jar target/avmOS.jar --trace 16384 $S/scott07.txt                    # sleep and the idle process
java -jar target/avmOS.jar 65536 $S/scott11.txt $S/scott12.txt           # shared memory, a lock and an event
java -jar target/avmOS.jar 65536 $T/inversion-low.txt $T/inversion-medium.txt $T/inversion-high.txt
java -jar target/avmOS.jar --no-priority-inheritance 65536 $T/inversion-low.txt $T/inversion-medium.txt $T/inversion-high.txt
java -jar target/avmOS.jar --trace --memory-map --page-size 4096 8192 $T/swap.txt   # page faults and swapping
java -jar target/avmOS.jar 64 $S/scott01.txt $S/scott05.txt $S/scott06.txt    # 64 bytes of memory: lots of page faults
```

A program is a text file with one instruction per line: `<decimal opcode> <operands> ;comment`, for example `6 r1, $20` (movi). The opcode table is in [Scotts_OriginalAssignment.md](Scotts_OriginalAssignment.md), and `src/main/resources/sample_programs/` has examples.

### Tests

`mvn package` runs the unit tests and the golden tests. A golden test runs a program and compares everything the OS prints with a file in `src/test/resources/expected/`, which was written by tracing the program by hand. The programs also give the same output with pages of 4, 64 and 4096 bytes.
