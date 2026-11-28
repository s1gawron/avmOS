# Learning notes: what each step teaches about how computers work

avmOS is built in 18 small steps. Each step adds one part of a computer or of an operating system. Each step also teaches one idea.

This file explains the idea of every step, shows where to find it in the code, and gives you something to run.

All 18 steps are done. Every section points at real files and real output.

Each step is one commit. To see the code as it was after a step, run `git checkout <commit>` with the commit from the table below, and `git checkout master` to come back.

## Before you start

Build the project once. Run all commands in the project folder. The `avmOS` function below is a short name for the jar.

```
mvn package
avmOS() { java -jar target/avmOS.jar "$@"; }
S=src/main/resources/sample_programs
T=src/test/resources/programs
```

`$S` holds the sample programs from the assignment. `$T` holds test programs written for these notes and for the tests. `avmOS` needs a memory size first, then the program files. The examples use `16384` bytes.

Every output in this file comes from a real run of the final version. Earlier versions printed less: for example, before step 8 an exit line had no counts of context switches and page faults.

## The big picture

| Step | Commit | The big idea |
| --- | --- | --- |
| 1. Boot | `6c9589f` | A machine starts at one entry point. RAM is limited. |
| 2. Machine code | `8d58dc2` | A program is only numbers. The encoding gives them meaning. |
| 3. The CPU | `53d6d3b` | Fetch, decode, execute. The instruction pointer is just a register. |
| 4. Address space | `dab3838` | A process sees its own memory. Touching memory it does not own is a fault. |
| 5. Decisions | `12d0f11` | `if` and loops are compare plus jump. |
| 6. The stack | `74efa2b` | Calls, recursion and return addresses. |
| 7. Processes | `43d62e8` | The OS keeps one record per program and gives each its own memory. |
| 8. Switching | `7c70f51` | The OS stops a program on a timer and runs another one. |
| 9. Priorities | `0140265` | The most important program that can run goes first. |
| 10. Sleep | `b347b46` | A program can wait. The OS runs something else meanwhile. |
| 11. Locks | `301d63e` | Two programs must not change shared data at the same time. |
| 12. Priority inversion | `4356c24` | A low-priority program can block a high-priority one. |
| 13. Events | `b78545d` | One program tells another that something happened. |
| 14. Paging | `2e7d4b7` | Virtual memory is cut into pages, and a table maps them to RAM. |
| 15. The heap | `f7024c1` | Programs ask for memory while they run. |
| 16. Demand paging | `75bd259` | Pages come into RAM only when needed, and go to disk when RAM is full. |
| 17. Shared memory | `853688e` | Two programs can use the same piece of RAM. |
| 18. Tracing | `ea5466b` | You can watch the whole machine work. |

---

## Step 1 — Boot ✅

### The idea

A computer starts in one fixed place. The first thing it needs is to know what it has to work with. For this machine, the most important number is the amount of RAM. The OS and every program must fit in it. RAM is limited and everyone shares it.

### How avmOS shows it

- `Main` is the entry point.
- `BootConfig` reads and checks the command line: the memory size, the program files and the options. It rejects wrong input at once, with a clear message.
- `BootConfigTest` checks each kind of wrong input. The tests are a safety net: you can change the code and know at once if something broke.

### Try it

```
$ avmOS
avmOS: expected a memory size and at least one program file
usage: avmOS [--dump] [--max-cycles N] [--memory-map] [--no-priority-inheritance] [--page-size N] [--page-replacement fifo|clock] [--trace] <memory bytes> <program1.txt> <program2.txt> ...
```

### In real computers

The firmware (BIOS or UEFI) finds out how much RAM there is and tells the OS. Booting is a chain: each part starts the next one, from the firmware to the OS to your programs. Linux also accepts boot parameters, for example to use less RAM than the machine has.

### Questions to think about

1. Why does the OS check its input before it starts anything?
2. What should happen when a program is bigger than the RAM?

---

## Step 2 — Machine code ✅

### The idea

A CPU understands only numbers. **Assembly** gives these numbers readable names (`movi r1, $20`). An **assembler** turns the names back into numbers. The numbers are the **machine code**.

In avmOS, one instruction is one **opcode** byte plus four bytes for each **operand**. Because every operand has the same size, the CPU can find the next instruction easily.

Three facts about the bytes:

- **Little-endian.** A 32-bit number is stored with its smallest byte first. The number 20 is `14 00 00 00`.
- **Two's complement.** A negative number is stored as 2^32 minus its absolute value. The number -19 is 2^32 − 19, which is `ed ff ff ff`.
- **Nothing tags an operand.** Register `r4` and the constant `$4` are both `04 00 00 00`. Only the opcode tells the CPU which one it is.

Jump offsets count **bytes**. That is why every instruction has a known size.

### How avmOS shows it

- `Opcode` lists the 36 opcodes with the kind of each operand. `Operand` is a register or a constant.
- `Assembler` has two jobs: check every line, then write the bytes. A bad line gives an `AssemblyException` with the line number.
- `Program.listing()` makes the hex dump for `--dump`.
- `SampleProgramsTest` checks that the jump offsets in the sample programs fit this encoding exactly.

### Try it

```
$ avmOS --dump 16384 $S/idle.txt
== src/main/resources/sample_programs/idle.txt (42 bytes, 6 instructions)
0000  06 04 00 00 00 00 00 00 00  movi r4, $0
0009  1a 04 00 00 00              setpriority r4
000e  06 01 00 00 00 14 00 00 00  movi r1, $20
0017  0b 01 00 00 00              printr r1
001c  06 02 00 00 00 ed ff ff ff  movi r2, $-19
0025  0d 02 00 00 00              jmp r2
```

Read the line at `001c`: the opcode `06`, then `02 00 00 00` (register 2), then `ed ff ff ff` (-19). The `jmp` at `0025` is 5 bytes long, so the next instruction is at 42. Then 42 − 19 = 23, which is `0x17`. That is the `printr`. The program loops forever.

### In real computers

x86 instructions have different lengths (1 to 15 bytes). ARM64 and RISC-V use 4 bytes for most instructions. Fixed width is simpler for the hardware. Variable width saves space. x86, RISC-V and almost all ARM systems are little-endian. Network protocols use the other order (big-endian).

### Questions to think about

1. What are the four bytes of `$256`?
2. Why can the CPU not tell from the bytes if an operand is a register?
3. Why do jumps use a distance and not an absolute address?

---

## Step 3 — The CPU ✅

### The idea

A CPU repeats three things without end:

1. **Fetch** the byte at the address in `eip` (the instruction pointer).
2. **Decode** it: find the opcode and read its operands.
3. **Execute** the instruction.

`eip` is just a register that holds a number. The CPU moves it to the next instruction **before** it executes the current one. That is why a jump offset counts from the next instruction.

Registers hold 32-bit numbers, and arithmetic wraps around. Nothing in memory says where a program ends. After the last instruction there are zeros, and zero is not an opcode, so the CPU stops with a fault.

Every instruction takes one **clock cycle**. Some things the CPU cannot do alone, such as ending the program. It asks the OS for them with a **trap**.

### How avmOS shows it

- `Cpu.step` does fetch, decode and execute for one instruction. It reads the bytes from memory. It never sees the `Instruction` objects of the assembler.
- `CpuContext` holds everything needed to pause and resume a program: the registers, `eip` and the flags (from step 4, the address space too).
- `Trap` is the request to the OS. `Exit` is the first one. `Fault` is different: it says the program did something impossible.
- `Kernel` runs the CPU and counts the clock cycles.
- `GoldenOutputTest` runs programs and compares all output with a file in `src/test/resources/expected`. I traced those files by hand before the code existed.

### Try it

```
$ avmOS 16384 $S/scott01.txt
[p1] r2 = 3276834
[p1] r2 = 3276869
[p1] exited after 12 clock cycles, 0 context switches, 0 page faults
```

The program has 12 instructions, and it took 12 cycles.

Save this as `wrap.txt`. It adds 1 to the biggest 32-bit number:

```
6 r1, $2147483647
1 r1
11 r1
27
```

```
$ avmOS 16384 wrap.txt
[p1] r1 = -2147483648
[p1] exited after 4 clock cycles, 0 context switches, 0 page faults
```

Now save a program without `exit` as `offend.txt`. It has one line: `6 r1, $1`.

```
$ avmOS 16384 offend.txt
[p1] fault at eip=0x0009: unknown opcode 0
[p1] r1=1 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=9 r10=8201 eip=0x0009 sf=0 zf=0
[p1] terminated after 1 clock cycles, 0 context switches, 0 page faults
```

The CPU ran off the end of the code. At address 9 there is a zero.

### In real computers

x86 calls `eip` the instruction pointer (`rip` in 64-bit mode). Other CPUs call it the program counter. A real CPU also handles interrupts and system calls, and these are the same idea as a trap. Java integers wrap around like these registers do. In C, signed overflow is undefined. Real instructions need different numbers of cycles. The assignment uses one cycle each to keep it simple.

### Questions to think about

1. Why does `eip` move before the instruction runs?
2. What does the CPU do if a program has no `exit`? Why?
3. Why are `Trap` and `Fault` two different things?

---

## Step 4 — Address space ✅

### The idea

A program does not use real RAM addresses. Each process gets its own **address space**, and it starts at 0. In avmOS, the address space has three regions with no gaps: the code, then 4 KB of global data, then 4 KB of stack.

A process **owns** only these bytes. The machine can have more RAM, but touching an address outside the address space is a fault. This is a **segmentation fault**. The OS checks the address, refuses it, prints the registers, and ends only that process. The other programs keep running.

A new process starts with:

- `r8` = its process id
- `r9` = the address where the global data starts
- `r10` = the address just above the stack (`sp`)

The address space is part of the CPU context. When the OS switches to another process, it switches the memory view together with the registers.

### How avmOS shows it

- `ProcessLayout` computes where the regions are.
- `AddressSpace` is what a program sees. `FlatAddressSpace` was the first version. It checks every access. Step 7 replaced it with `BaseLimitAddressSpace`, and step 14 with `PagedAddressSpace`. Both do the same checks.
- `Kernel.load` builds the address space and sets the first registers.
- Five new opcodes use memory: `movmr`, `movrm`, `movmm`, `printm` and `memoryclear`.
- Tests: `BaseLimitAddressSpaceTest` (it began as `FlatAddressSpaceTest`), and the programs `layout.txt`, `memory.txt` and `segfault.txt`.

### Try it

```
$ avmOS 16384 $T/layout.txt
[p1] r8 = 1
[p1] r9 = 16
[p1] r10 = 8208
[p1] exited after 4 clock cycles, 0 context switches, 0 page faults
```

The code has 16 bytes, so the data starts at 16. The stack ends at 16 + 4096 + 4096 = 8208.

```
$ avmOS 16384 $T/segfault.txt
[p1] fault at eip=0x0012: invalid memory access at address 8220
[p1] r1=8220 r2=7 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=28 r10=8220 eip=0x0012 sf=0 zf=0
[p1] terminated after 2 clock cycles, 0 context switches, 0 page faults
```

The program writes to the first address after its stack. That address is in RAM, but the process does not own it.

```
$ avmOS 1024 $S/scott01.txt
[p1] r2 = 3276834
[p1] r2 = 3276869
[p1] exited after 12 clock cycles, 0 context switches, 0 page faults
```

The process needs 8284 bytes, but the machine has only 1024. In step 4 this run stopped with "does not fit in memory". Since step 16 (virtual memory) it runs: the pages that have no frame are kept in a swap file and come back when they are used. `scott01` uses only its code pages, and they all fit, so it does not even need a page fault.

Now read `memory.txt` and its output:

```
$ avmOS 16384 $T/memory.txt
[p1] [121] = 255
[p1] r4 = 255
[p1] [122] = -16777216
[p1] [121] = 0
[p1] [125] = 255
[p1] exited after 17 clock cycles, 0 context switches, 0 page faults
```

The program stores 255 at address 121 and copies it to address 125. The line `[122] = -16777216` reads four bytes, from address 122 to 125. They are `00 00 00 ff`. The first byte is the smallest one, so the `ff` is the biggest byte of the number: `0xff000000`. As a signed 32-bit number, that is −16777216.

### In real computers

A Linux process also has regions for code, data, heap and stack. A bad access gives the process the signal `SIGSEGV`. On Windows it is an "access violation". On x86, the register `CR3` points to the page tables of the running process. A context switch changes `CR3`. avmOS keeps the address space in the CPU context for the same reason. Some CPUs refuse to read a number from an address that is not a multiple of 4. x86 allows it, and so does avmOS.

### Questions to think about

1. Why must a segfault end only one process and not the whole machine?
2. Why does the OS give the program `r9` and `r10`, and not use fixed addresses?
3. The stack region is right above the data region. What could happen to the data if the stack could grow without a limit? (Step 6 answers this.)

---

## Step 5 — Decisions ✅

### The idea

A CPU has no `if` and no `while`. It has two instructions that work together:

- **Compare** looks at two numbers and sets **flags**. In avmOS, `SF` means "the first number is smaller", and `ZF` means "the numbers are equal".
- **Conditional jump** reads the flags. It either changes `eip` or it does nothing.

A loop is a jump backward. The flags are the only link between the compare and the jump.

In avmOS a jump takes a register with a distance in bytes, counted from the next instruction. The program works at any address. This is **position-independent code**.

The CPU does **not** check where a jump goes. A bad target is a fault at the next fetch. A jump into the middle of an instruction runs whatever bytes it finds there.

### How avmOS shows it

- `Cpu` has `compare` and `jump`. Compare uses a true signed comparison and sets both flags every time.
- The assignment text has two mistakes. `je` says "jump if ZF is clear", but it must jump when the numbers are equal. `jgt` says "if SF is clear", which would also jump when equal. avmOS jumps only when the first number is strictly greater.
- `CpuTest` has tests for compare and jump, including the overflow case and the bad targets. The goldens `scott05`, `idle-n` and `idle` run whole programs.

### Try it

```
$ avmOS --max-cycles 12 16384 $S/idle.txt
[p1] r1 = 20
[p1] r1 = 20
[p1] r1 = 20
avmOS: stopped after 12 clock cycles (--max-cycles)
```

The idle program never ends. The option `--max-cycles` stops it. Three setup instructions run, then the loop of 3 instructions runs 3 times.

```
$ avmOS 16384 $S/scott05.txt
[p1] [244] = 255
[p1] [255] = 255
[p1] r3 = 255
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] exited after 30 clock cycles, 0 context switches, 0 page faults
```

Each `r1 = 244` comes after a jump that skips an `exit`: `jmp`, `jlt`, `jgt` and `je`.

`idle-n.txt` counts to 100. It prints `[p1] r1 = 20` 100 times, then `[p1] exited after 604 clock cycles, 0 context switches, 0 page faults`.

Now save this as `middle.txt`:

```
6 r1, $5
13 r1
6 r2, $27
```

```
$ avmOS 16384 middle.txt
[p1] exited after 3 clock cycles, 0 context switches, 0 page faults
```

The `jmp` goes 5 bytes into the next instruction. There, the constant `27` is read as an opcode. The opcode 27 is `exit`.

### In real computers

x86 has the flags `ZF`, `SF`, `CF` and `OF`. The flag `OF` (overflow) exists because a subtraction can overflow: the biggest negative number minus 1 wraps to a positive number. A signed "less than" test on x86 uses `SF` and `OF` together. avmOS compares the numbers directly instead. Relative jumps are normal on x86 and ARM. On x86, instructions have different lengths, so starting at another byte can give a different instruction. Some attacks use this.

### Questions to think about

1. How would you write a loop that runs 10 times with compare and jump?
2. Why must `jgt` look at `ZF` too?
3. In `idle-n.txt`, how many instructions run in one pass of the loop?

---

## Step 6 — The stack ✅

### The idea

A program needs a place for return addresses and for temporary values. This place is the **stack**. It is last-in, first-out. The register `sp` holds the address of the last word pushed. The stack grows towards lower addresses:

- **push**: `sp` goes down by 4, then the value is written there.
- **pop**: the value is read, then `sp` goes up by 4.

`call` pushes the address of the next instruction and jumps. `ret` pops that address into `eip`. A procedure can be called from anywhere and still return to the right place.

**Recursion** works because each call has its own return address on the stack.

The stack is finite. A procedure that calls itself forever fills it. This is a **stack overflow**. avmOS stops a push below the stack region, so the stack cannot write over the data under it.

`ret` trusts the stack. If the stack holds a wrong number, `ret` jumps there.

One more rule: an instruction that faults must change nothing. The CPU checks everything first and changes `sp` and the registers last. The instruction can then run again. Step 16 needs this.

### How avmOS shows it

- `Cpu` has `push`, `pop` and `call`. `CpuContext` holds the stack limits, and `Kernel.load` sets them from `ProcessLayout`.
- Faults: `stack overflow`, `stack underflow` and `invalid stack pointer`.
- `CpuTest` has tests for push, pop, call, overflow, underflow and faults that must change nothing. The goldens are `scott03`, `scott04`, `scott06`, `recursion`, `overflow` and `underflow`.

### Try it

`recursion.txt` counts down from 3 and then counts up again as the calls return:

```
$ avmOS 16384 $T/recursion.txt
[p1] r1 = 3
[p1] r1 = 2
[p1] r1 = 1
[p1] r1 = 1
[p1] r1 = 2
[p1] r1 = 3
[p1] exited after 41 clock cycles, 0 context switches, 0 page faults
```

`overflow.txt` calls itself forever:

```
$ avmOS 16384 $T/overflow.txt
[p1] fault at eip=0x0009: stack overflow
[p1] r1=0 r2=-14 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=14 r10=4110 eip=0x0009 sf=0 zf=0
[p1] terminated after 2049 clock cycles, 0 context switches, 0 page faults
```

The stack has 1024 words. The 1024 calls work, and each takes 2 instructions. The `movi` of the 1025th round runs, and then its `call` faults. That makes 2049 cycles. `r10 = 4110` is the bottom of the stack.

`underflow.txt` is one `ret` with nothing on the stack:

```
$ avmOS 16384 $T/underflow.txt
[p1] fault at eip=0x0000: stack underflow
[p1] r1=0 r2=0 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=1 r10=8193 eip=0x0000 sf=0 zf=0
[p1] terminated after 0 clock cycles, 0 context switches, 0 page faults
```

### In real computers

On x86, `call` pushes the return address and `ret` pops it. A **buffer overflow** attack writes over a return address on the stack, so `ret` jumps to the attacker's code. Operating systems often put an unmapped guard page next to the stack, so an overflow is a fault. Java throws `StackOverflowError` for the same problem. Real CPUs make a faulting instruction restartable: after the OS fixes the cause, the same instruction runs again.

### Questions to think about

1. Why does `ret` need a stack? Could the CPU keep the return address in a register instead? What would break?
2. Why must a stack overflow be a fault and not silent?
3. Draw the stack of `recursion.txt` at its deepest point. What is on it?

---

## Step 7 — Processes ✅

### The idea

A program on disk is only a file. When the OS loads it, it becomes a **process**. The OS keeps one record for each process: the **process control block** (PCB). The PCB holds everything the OS knows about the process: its id, its registers and `eip`, its state, and its memory.

All processes share one RAM. In step 7, the OS gave each process one block of RAM. The CPU added the start of the block (the **base**) to every address and checked the address against the size of the block (the **limit**). A **free list** recorded the free blocks. The loader took the first free block that was big enough (**first-fit**). When a process ended, its block went back to the list and joined its free neighbors (**coalescing**).

Blocks cause a problem: **external fragmentation**. Free memory can be in many small pieces. Then a big program does not fit, although there are enough free bytes in total. Step 14 removes this problem with paging.

When a process ends, the OS must give back everything that the process had: its memory and its PCB.

### How avmOS shows it

- `Pcb` is the process control block. `ProcessTable` finds a PCB by its pid.
- `Kernel.load` is the loader. It loads all programs at boot. The pid is the position of the program on the command line.
- In step 7, `BaseLimitAddressSpace` did the base and limit check, and `FreeList` kept the free blocks. Today the kernel uses paging (step 14), and `FreeList` manages the heap (step 15).
- `FreeListTest.externalFragmentationFreeMemoryInTheWrongShape` shows the problem: 40 bytes are free, but a request for 35 bytes fails, because the biggest free piece has 30 bytes.

### Try it

```
$ avmOS --memory-map 65536 $S/scott01.txt $S/scott02.txt
[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)
[p1] loaded: 8284 bytes (92 code + 4096 data + 4096 stack) in 2071 pages of 4 bytes, frames 0..2071
[p2] loaded: 8262 bytes (70 code + 4096 data + 4096 stack) in 2066 pages of 4 bytes, frames 2071..4137
memory: free frames 4137..16384 (12247 of 16384)
[p1] r2 = 3276834
[p2] r4 = 99
[p2] exited after 10 clock cycles, 0 context switches, 0 page faults
[p2] memory freed: frames 2071..4137
memory: free frames 2071..16384 (14313 of 16384)
[p1] r2 = 3276869
[p1] exited after 12 clock cycles, 1 context switches, 0 page faults
[p1] memory freed: frames 0..2071
memory: free frames 0..16384 (16384 of 16384)
```

Each process gets its own part of the RAM. Since step 14 the map counts frames of 4 bytes. Frames 0..2071 are the bytes 0..8284: the same block that step 7 gave to p1. When p2 ends, its frames join the free frames after them. When p1 ends, all the memory is free again.

### In real computers

Linux keeps the PCB of a process in a structure called `task_struct`. The command `ps` lists the processes. The x86 CPU also has base and limit values: each of its segments has a base address and a limit. Most systems today use paging instead, so external fragmentation of the RAM is not a problem for them.

### Questions to think about

1. What must the OS store about a process, so that it can stop the process and start it again later?
2. Why does first-fit leave small free pieces?
3. Why does the OS clear the memory of a process before the process starts? (Hint: the memory had an owner before.)

---

## Step 8 — Switching ✅

### The idea

One CPU runs one program at a time. To run several programs "at the same time", the OS gives each program a short turn: a **time quantum**. In avmOS a quantum is 10 clock cycles. When the quantum is over and another process waits, the OS stops the running process and runs the other one. This is **preemption**.

To stop a process and start it again later, the OS saves its context (registers, `eip`, flags) in its PCB and loads the context of the next process. This is a **context switch**. In avmOS the address space is part of the context, so a switch also changes the memory that the CPU sees.

The CPU always needs something to run. When no process is ready, the OS runs the **idle process**. In avmOS it is `idle.txt`, with pid 0. It runs only when no other process can.

### How avmOS shows it

- `Scheduler` keeps the ready processes in a queue. A process whose quantum is over goes to the back.
- `Kernel.runTurn` runs a process for one quantum. `endOfQuantum` decides if there is a switch.
- A switch counts only when the CPU goes to another process. A process that is alone never counts a switch, even after many quanta.
- Every exit line shows the counts of clock cycles, context switches and page faults.

### Try it

```
$ avmOS 65536 $S/scott01.txt $S/scott06.txt
[p1] r2 = 3276834
[p2] r1 = 1
[p2] r1 = 2
[p2] r1 = 3
[p2] r1 = 4
[p1] r2 = 3276869
[p1] exited after 12 clock cycles, 1 context switches, 0 page faults
[p2] r1 = 56
[p2] r1 = 56
[p2] exited after 21 clock cycles, 1 context switches, 0 page faults
```

p1 runs 10 cycles and prints once. Then p2 runs 10 cycles and prints 4 times. Then p1 runs its last 2 instructions and ends. p2 runs on alone. Its quantum ends once more, but nobody waits, so there is no switch.

`--trace` (step 18) shows the decisions of the OS:

```
$ avmOS --trace 65536 $S/scott01.txt $S/scott06.txt | grep "os:"
t=0 os: run p1
t=10 os: p1 used its quantum
t=10 os: run p2
t=20 os: p2 used its quantum
t=20 os: run p1
t=22 os: run p2
```

### In real computers

A hardware timer sends an **interrupt** at fixed times. The OS then decides if another process must run. A context switch costs time: the registers are saved and loaded, and the caches lose data that the old process used. When nothing can run, Linux runs an idle task. On x86 it stops the CPU with the `hlt` instruction until the next interrupt, which saves power.

### Questions to think about

1. Without a timer, what happens to a program that never gives the CPU back?
2. Why should the quantum not be very short? Why not very long?
3. Why must the idle process never end?

---

## Step 9 — Priorities ✅

### The idea

Some programs are more important than others. Each process has a **priority** from 0 to 31. A higher number is more important. The scheduler keeps one queue for each priority and always takes the first process of the highest queue that is not empty. Processes with the same priority still take turns.

A process can change its own priority with `setpriority`. If it lowers its priority below a waiting process, it gives up the CPU at once.

There is a danger: **starvation**. A low-priority process can wait forever, if a more important process always wants the CPU.

### How avmOS shows it

- `Scheduler` has 32 queues. A new process has priority 8 (`Pcb.DEFAULT_PRIORITY`). The idle process has priority 0.
- `setpriority` is a request to the OS (`Trap.SetPriority`). A priority outside 0..31 is ignored.
- After every instruction, the kernel checks if a ready process is more important than the running one.
- `KernelTest.aHighPriorityProcessThatNeverStopsStarvesTheOthers` shows starvation: a process with priority 20 that loops forever keeps a ready process with priority 8 away from the CPU.

### Try it

```
$ avmOS 65536 $S/idle-n.txt $S/scott05.txt | grep -v "r1 = 20"
[p2] [244] = 255
[p2] [255] = 255
[p2] r3 = 255
[p2] r1 = 244
[p2] r1 = 244
[p2] r1 = 244
[p2] r1 = 244
[p2] exited after 30 clock cycles, 0 context switches, 0 page faults
[p1] exited after 604 clock cycles, 1 context switches, 0 page faults
```

`grep` hides the 100 lines `[p1] r1 = 20`. `idle-n.txt` lowers its priority to 0 in its 4th instruction. `scott05` (priority 8) waits, so `idle-n` steps aside at once: 1 context switch. `scott05` then runs all its 30 cycles without a switch, because the only waiting process is less important. Only then does `idle-n` print its 100 lines.

### In real computers

Windows has 32 priority levels, from 0 to 31, like avmOS. Linux gives normal processes a "nice" value from -20 to 19, and a lower value is more important. Many schedulers raise the priority of a process that waits for a long time (**aging**), so that it does not starve.

### Questions to think about

1. Why does the scheduler use one queue for each priority, and not one queue sorted by priority?
2. How could the OS prevent starvation?
3. Why does `idle-n.txt` lower its own priority?

---

## Step 10 — Sleep ✅

### The idea

A process often has to wait: for a disk, for a network packet, or only for some time. A process that waits must not use the CPU. It leaves the ready queue and goes into another state. avmOS has four **process states**:

- READY: it waits for the CPU.
- RUNNING: it is on the CPU.
- SLEEPING: it waits for some time to pass, or forever.
- BLOCKED: it waits for a lock or an event (steps 11 and 13).

`sleep r1` puts the process to sleep for the number of clock cycles in `r1`. After every clock cycle the OS checks the sleepers and wakes those whose time has come. This is the job of a timer. `sleep 0` sleeps forever.

When every process sleeps, the idle process runs. When no process is ready and no sleeper will ever wake up, nothing can run again. The OS then stops and says who waits for what.

### How avmOS shows it

- `SleepQueue` keeps the sleepers, ordered by wake-up time.
- `Kernel.wakeSleepers` runs after every instruction. A woken process that is more important than the running one takes the CPU at once.
- Going to sleep counts as a context switch: the CPU goes to another process.

### Try it

```
$ avmOS 16384 $S/scott07.txt
[p0] r1 = 20
[p0] r1 = 20
[p0] r1 = 20
[p1] r1 = 1
[p1] r1 = 2
[p1] r1 = 3
[p1] r1 = 4
[p1] r1 = 56
[p1] r1 = 56
[p1] exited after 23 clock cycles, 1 context switches, 0 page faults
```

p1 sleeps 11 cycles after its 3rd instruction. No other process is ready, so the idle process (p0) runs and prints 20 three times. When p1 wakes up, it takes the CPU from the idle process at once.

```
$ avmOS 16384 $T/sleep-forever.txt
[p1] r8 = 1
avmOS: halted, every process waits forever: [p1] sleeps forever
```

### In real computers

The command `ps` shows the state of each process, for example `R` for running and `S` for sleeping. Most processes sleep most of the time, because they wait for input. A system call such as `sleep()` or `read()` takes the process out of the ready queue until a timer or a device wakes it up.

### Questions to think about

1. Why is it bad if a waiting process checks the clock in a loop, instead of sleeping?
2. What would happen if the OS let the idle process run forever when every process sleeps forever?
3. Why does a woken process with a higher priority take the CPU at once, and not at the end of the quantum?

---

## Step 11 — Locks ✅

### The idea

Two processes that change the same data at the same time can give wrong results. This is a **race condition**. The part of a program that changes shared data is a **critical section**. Only one process may be in it at a time. This is **mutual exclusion**.

A **lock** (also: mutex) gives mutual exclusion. A process takes the lock before the critical section and gives it back after. If another process owns the lock, the process is **blocked**: it waits in the queue of the lock and uses no CPU time. When the owner releases the lock, the OS gives it to one waiter: the one with the highest priority.

Locks bring a new danger: **deadlock**. Process A holds lock 1 and waits for lock 2. Process B holds lock 2 and waits for lock 1. Neither can ever go on.

### How avmOS shows it

- `Locks` has 10 locks, numbered 1 to 10. `acquirelock` and `releaselock` are requests to the OS.
- A release gives the lock straight to the waiter with the highest priority. That waiter already owns the lock when it runs again.
- When a process ends while it holds a lock, the OS gives the lock to the next waiter. Without this, the waiters would wait forever.
- The halting message names every wait, so it also explains a deadlock. `KernelTest.aCircularWaitIsADeadlockAndTheOsSaysSo` makes one.

### Try it

`prog01.txt` takes lock 10 and then sleeps forever. `prog02.txt` wants lock 10:

```
$ avmOS 65536 $S/prog01.txt $S/prog02.txt
[p1] r8 = 1
[p1] r2 = 11
[p2] r8 = 2
avmOS: halted, every process waits forever: [p1] sleeps forever, [p2] waits for lock 10 (held by [p1])
```

Two copies of `scott08.txt` both use lock 1. The trace shows the second copy wait:

```
$ avmOS --trace 65536 $S/scott08.txt $S/scott08.txt | grep "os:"
t=0 os: run p1
t=10 os: p1 used its quantum
t=10 os: run p2
t=12 os: p2 waits for lock 1 (held by p1)
t=12 os: run p1
t=20 os: p2 gets lock 1
t=21 os: run p2
```

p1 owns lock 1 when its quantum ends. p2 wants the lock at t=12 and is blocked, so p1 runs again. p1 releases the lock at t=20, and p2 gets it.

### In real computers

On Linux, a mutex in a program uses a "futex": a waiting thread sleeps in the kernel until the owner releases the mutex. Inside the kernel, short critical sections use **spinlocks**: the CPU tries again and again, because sleeping would cost more than the wait. Most systems do not detect deadlocks. They prevent them, for example by taking locks always in the same order.

### Questions to think about

1. Why is a blocked process better than a process that tries again in a loop?
2. Why does the OS give the lock straight to the waiter, instead of making the lock free?
3. Two programs both need locks 1 and 2. How can they avoid a deadlock?

---

## Step 12 — Priority inversion ✅

### The idea

Priorities and locks together have a trap. A low-priority process L holds a lock. A high-priority process H wants the lock and is blocked. Now a medium-priority process M runs. M does not need the lock, but it is more important than L, so L does not run. L cannot release the lock, so H waits for M: a less important process. This is **priority inversion**.

The fix is **priority inheritance**. While H waits for the lock of L, L runs with the priority of H. Then M cannot stop L. When L releases the lock, it gets its own priority back.

This step also adds `terminateprocess`: a process can end another process. The OS must then clean up everything that the victim had, in any state: its place in a queue, its locks and its memory.

### How avmOS shows it

- A PCB has its own priority (`basePriority()`) and an effective priority (`priority()`). The scheduler uses the effective priority.
- After every lock event, `Kernel.updatePriorities` asks `Locks.effectivePriorities`: every lock owner gets at least the priority of each of its waiters. This also works along chains of waits.
- `--no-priority-inheritance` switches the fix off, so you can see the problem.
- `Kernel.endProcess` is the one place where a process ends: after an exit, after a fault and after `terminateprocess`.

### Try it

p1 has a low priority, p2 a medium one and p3 a high one. p3 needs lock 1, which p1 holds:

```
$ avmOS 65536 $T/inversion-low.txt $T/inversion-medium.txt $T/inversion-high.txt
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p3] r8 = 3
[p3] r8 = 3
[p3] exited after 8 clock cycles, 1 context switches, 0 page faults
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] exited after 10 clock cycles, 1 context switches, 0 page faults
[p1] r8 = 1
[p1] exited after 12 clock cycles, 2 context switches, 0 page faults
```

```
$ avmOS --no-priority-inheritance 65536 $T/inversion-low.txt $T/inversion-medium.txt $T/inversion-high.txt
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] r8 = 2
[p2] exited after 10 clock cycles, 1 context switches, 0 page faults
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p1] r8 = 1
[p3] r8 = 3
[p3] r8 = 3
[p3] exited after 8 clock cycles, 1 context switches, 0 page faults
[p1] r8 = 1
[p1] exited after 12 clock cycles, 2 context switches, 0 page faults
```

With inheritance, p3 ends first. Without it, p2 runs first and p3 ends after it: p3 waited for a less important process.

The trace shows when p1 gets the high priority and when it loses it:

```
$ avmOS --trace 65536 $T/inversion-low.txt $T/inversion-medium.txt $T/inversion-high.txt | grep "os:.*priority"
t=4 os: p1 priority 2
t=6 os: p2 priority 10
t=10 os: p3 priority 20
t=12 os: p1 inherits priority 20
t=18 os: p1 priority back to 2
```

### In real computers

In 1997, the Mars Pathfinder lander restarted again and again on Mars. The cause was priority inversion between three tasks. The engineers switched on priority inheritance for the lock from Earth, and the problem stopped. POSIX threads offer the same fix with the option `PTHREAD_PRIO_INHERIT`. On Linux, `kill` ends another process, and the kernel cleans up after it.

### Questions to think about

1. Why does it help to raise the priority of L, and not to lower the priority of M?
2. What if L waits for another lock, which an even less important process holds? (Look at `LocksTest.inheritanceGoesAlongAChain`.)
3. Why is it dangerous that any process may end any other process?

---

## Step 13 — Events ✅

### The idea

A lock keeps processes apart. But sometimes processes must work together: one process must wait until another one has done its part. An **event** lets one process tell others: "it has happened".

An event is a flag with two states: signaled or not signaled. `waitevent` blocks the process until the event is signaled. `signalevent` wakes every process that waits on the event, and then the event is not signaled any more. If nobody waits, the event stays signaled, and the next `waitevent` passes at once. So the signal is not lost.

An event is a flag, not a counter. Two signals before a wait let only one wait pass.

### How avmOS shows it

- `Events` has 10 events, numbered 1 to 10. An event has no owner, so there is no priority inheritance.
- `waitevent` blocks like a lock (state BLOCKED). A woken process that is more important than the signaler takes the CPU from it.

### Try it

`scott09.txt` signals event 1, and `scott10.txt` waits for it. They print nothing, so look at the context switches:

```
$ avmOS 65536 $S/scott10.txt $S/scott09.txt
[p2] exited after 9 clock cycles, 0 context switches, 0 page faults
[p1] exited after 9 clock cycles, 1 context switches, 0 page faults
```

```
$ avmOS 65536 $S/scott09.txt $S/scott10.txt
[p1] exited after 9 clock cycles, 0 context switches, 0 page faults
[p2] exited after 9 clock cycles, 0 context switches, 0 page faults
```

```
$ avmOS 65536 $S/scott10.txt
avmOS: halted, every process waits forever: [p1] waits for event 1
```

In the first run, the waiter comes first and is blocked: 1 context switch. In the second run, the signal comes first and the event stays signaled, so the wait passes: 0 context switches. In the third run, nobody signals.

### In real computers

Windows has event objects: `SetEvent` signals an event, and `WaitForSingleObject` waits for it. An "auto-reset" event becomes not signaled when a waiter goes on. POSIX programs use condition variables for the same job. A classic bug is the **lost wake-up**: the signal comes before the wait, and the waiter sleeps forever. An event that stays signaled prevents it.

### Questions to think about

1. Why can a lock not do the job of an event?
2. What would go wrong in `scott09` and `scott10` if the event did not stay signaled?
3. Why is an event with a counter (a semaphore) sometimes better?

---

## Step 14 — Paging ✅

### The idea

Step 7 gave each process one block of RAM, and blocks cause external fragmentation. **Paging** fixes this. The OS cuts the virtual address space of a process into **pages** of equal size, and the RAM into **frames** of the same size. A **page table** says which frame holds each page. Any free frame fits any page, so the pages of one process can be anywhere in RAM, in any order.

The CPU translates every address: `page = address / page size`, `offset = address % page size`, and the byte is at `frame × page size + offset`. The page size is a power of two, so the page number is simply the high bits of the address, and the offset is the low bits.

The last page of a process is usually not full. Those bytes are wasted. This is **internal fragmentation**.

The page table belongs to the process. A context switch to another process changes the page table, and with it the whole view of the memory.

### How avmOS shows it

- `PageTable` is in the PCB. `PagedAddressSpace` translates every access, also the fetch of every instruction.
- `FrameAllocator` keeps the free frames. `FrameAllocatorTest.framesDoNotHaveToBeNeighborsSoThereIsNoExternalFragmentation` uses 4 free frames in two places, where a block would not fit.
- `--page-size N` sets the size of a page, from 4 to 65536 bytes. The default is 4.
- The output of a program does not depend on the page size: the golden tests run every program with pages of 4, 64 and 4096 bytes.

### Try it

```
$ avmOS --memory-map --page-size 4096 65536 $S/scott05.txt
[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)
[p1] loaded: 8414 bytes (222 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..3
memory: free frames 3..16 (13 of 16)
[p1] [244] = 255
[p1] [255] = 255
[p1] r3 = 255
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] exited after 30 clock cycles, 0 context switches, 0 page faults
[p1] memory freed: frames 0..3
memory: free frames 0..16 (16 of 16)
```

```
$ avmOS --page-size 64 16384 $S/scott05.txt
[p1] [244] = 255
[p1] [255] = 255
[p1] r3 = 255
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] r1 = 244
[p1] exited after 30 clock cycles, 0 context switches, 0 page faults
```

`scott05` needs 8414 bytes, so it gets 3 pages of 4096 bytes: 12288 bytes. 3874 bytes of the last page are not used. With pages of 64 bytes, the program prints exactly the same.

### In real computers

x86 and ARM computers usually use pages of 4 KiB, and they also have huge pages of 2 MiB. On x86, the register `CR3` holds the address of the page table of the running process. A look-up in the page table for every access would be slow, so the CPU keeps recent translations in a small cache: the **TLB**.

### Questions to think about

1. Why must the page size be a power of two on real hardware?
2. What do big pages cost? What do small pages cost?
3. Why can a 4-byte integer be split over two frames that are far apart?

---

## Step 15 — The heap ✅

### The idea

A program does not always know before it runs how much memory it needs. It asks the OS while it runs: `alloc` gives it a block of memory, and `freememory` gives the block back. This memory is the **heap**. In avmOS the heap starts right after the stack.

The heap uses the free list of step 7, now for virtual addresses: first-fit, and freed blocks join their free neighbors. The OS puts frames only under the pages that a block uses. When no block uses a page any more, its frame goes back.

A new block is always cleared, so a process never sees old data. A block that was freed must not be used any more. avmOS checks every access, so a **use after free** is a fault.

### How avmOS shows it

- `Heap` manages the virtual addresses of the heap. `Kernel.allocate` and `Kernel.freeMemory` put frames under its pages and take them back.
- Sizes are rounded up to 4 bytes, so every block starts on a word.
- When a process ends, all its blocks are freed, also those that it never gave back.

### Try it

`scott13.txt` takes three blocks and frees them. `--memory-map` shows which frames each block gets:

```
$ avmOS --memory-map 65536 $S/scott13.txt
[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)
[p1] loaded: 8343 bytes (151 code + 4096 data + 4096 stack) in 2086 pages of 4 bytes, frames 0..2086
memory: free frames 2086..16384 (14298 of 16384)
[p1] alloc 4 bytes: 8344..8348 (4 bytes), new frames 2086..2087
[p1] alloc 33 bytes: 8348..8384 (36 bytes), new frames 2087..2096
[p1] free 8344..8348, frames given back 2086..2087
[p1] alloc 17 bytes: 8384..8404 (20 bytes), new frames 2086..2087, 2096..2100
[p1] free 8348..8384, frames given back 2087..2096
[p1] free 8384..8404, frames given back 2086..2087, 2096..2100
[p1] exited after 19 clock cycles, 0 context switches, 0 page faults
[p1] memory freed: frames 0..2086
memory: free frames 0..16384 (16384 of 16384)
```

The block of 4 bytes is freed. The block of 17 bytes (20 after rounding) does not fit in the hole of 4 bytes, so it goes after the second block. Its frames are 2086 and 2096..2099: the freed frame is used again. The frames of a block do not have to be neighbors.

```
$ avmOS 16384 $T/heap.txt
[p1] r2 = 8288
[p1] [8288] = 77
[p1] r4 = 8288
[p1] [8288] = 0
[p1] r6 = 8296
[p1] exited after 14 clock cycles, 0 context switches, 0 page faults
```

`heap.txt` writes 77, frees the block and takes a new block. It gets the same address, but the memory is clear. A block of one million bytes also works. It is more than the machine has, but its pages get frames only when they are used (step 16).

```
$ avmOS 16384 $T/use-after-free.txt
[p1] fault at eip=0x0017: invalid memory access at address 8224
[p1] r1=8 r2=8224 r3=0 r4=0 r5=0 r6=0 r7=0 r8=1 r9=29 r10=8221 eip=0x0017 sf=0 zf=0
[p1] terminated after 3 clock cycles, 0 context switches, 0 page faults
```

### In real computers

In C, `malloc` and `free` manage the heap of a program. They ask the OS for big pieces of memory with system calls such as `brk` and `mmap`, and cut them into blocks. `malloc` does not clear a block, but `calloc` does. The OS always clears the memory that it gives to a process, so that no process can read the data of another process. C does not check for a use after free. Tools such as Valgrind and AddressSanitizer find it.

### Questions to think about

1. Why can the OS not move a block to another address after `alloc`?
2. What is the difference between internal fragmentation in the heap and in a page?
3. What could a program read if the OS did not clear new memory?

---

## Step 16 — Demand paging ✅

### The idea

With paging, a page does not have to be in RAM. It can also be on the disk. The OS puts a page into RAM only when the program uses it. This is **demand paging**. A process can then be bigger than the RAM.

When a program touches a page that is not in RAM, the CPU raises a **page fault**. This is not an error. The OS brings the page into a frame and runs the same instruction again. This works only because a faulting instruction has no effect: the rule from step 6.

When no frame is free, the OS chooses a **victim** page and moves it to a file on the disk: the **swap file**. A page that did not change since it came from the swap file is not written again. The **dirty bit** says if the page changed. There are two ways to choose the victim:

- **FIFO**: the page that came into RAM first goes first.
- **Clock** (second chance): a page that was used recently (its **referenced bit** is set) gets a second chance.

When the RAM is much too small, the processes spend most of their time with page faults. This is **thrashing**.

### How avmOS shows it

- `PagedAddressSpace` throws `PageFault` for a page that has no frame. `Pager` finds a frame, writes the victim to the `SwapFile` of its owner if necessary, and reads the page back or fills it with zeros.
- `PageTable` has a referenced bit and a dirty bit for every page, like a real page table entry.
- The pages that the current instruction already touched are pinned: the OS cannot throw them out while the instruction runs again.
- `--page-replacement fifo|clock` chooses the method. `PagerTest` shows Belady's anomaly: with FIFO, more memory can give more page faults (9 with 3 frames, 10 with 4).

### Try it

`swap.txt` uses 3 pages, but there are only 2 frames:

```
$ avmOS --memory-map --page-size 4096 8192 $T/swap.txt
[p0] idle loaded in OS memory (42 code + 4096 data + 4096 stack)
[p1] loaded: 8240 bytes (48 code + 4096 data + 4096 stack) in 3 pages of 4096 bytes, frames 0..2, 1 pages not in memory
memory: no free frames
[p1] [5000] = 7
[p1] r3 = 9
[p1] exited after 8 clock cycles, 0 context switches, 3 page faults
[p1] swap: 2 pages written, 2 pages read
[p1] memory freed: frames 0..2
memory: free frames 0..2 (2 of 2)
```

```
$ avmOS --trace --page-size 4096 8192 $T/swap.txt | grep "os:.*page fault"
t=4 os: p1 page fault on page 2 -> frame 1, page 1 of p1 out (written to swap), zero-filled
t=5 os: p1 page fault on page 1 -> frame 1, page 2 of p1 out (written to swap), read from swap
t=6 os: p1 page fault on page 2 -> frame 1, page 1 of p1 out (clean, not written), read from swap
```

The third page fault throws out page 1 without a write: page 1 came from the swap file and did not change.

Here, three programs run in 64 bytes of RAM (16 frames of 4 bytes). Each program is about 130 times bigger than the machine:

```
$ avmOS 64 $S/scott01.txt $S/scott05.txt $S/scott06.txt | grep exited
[p1] exited after 12 clock cycles, 1 context switches, 8 page faults
[p2] exited after 30 clock cycles, 2 context switches, 61 page faults
[p3] exited after 21 clock cycles, 2 context switches, 38 page faults
```

```
$ avmOS --page-replacement fifo 64 $S/scott01.txt $S/scott05.txt $S/scott06.txt | grep exited
[p1] exited after 12 clock cycles, 1 context switches, 8 page faults
[p2] exited after 30 clock cycles, 2 context switches, 61 page faults
[p3] exited after 21 clock cycles, 2 context switches, 40 page faults
```

The programs print the same as with enough memory. Only the page faults show the cost. Clock gives `scott06` 38 page faults, and FIFO gives it 40.

### In real computers

Linux uses demand paging for every program: a program starts with almost nothing in RAM. The swap space is a partition or a file. The kernel chooses its victims with a method that is close to the clock, and it writes a page only if the page is dirty. The hardware sets the referenced bit and the dirty bit in the page table entry by itself. When a computer thrashes, the disk works all the time and the programs become very slow.

### Questions to think about

1. Why must a faulting instruction have no effect before the OS brings the page in?
2. Why is a clean page cheaper to throw out than a dirty page?
3. How can more memory give more page faults with FIFO? Try the page string in `PagerTest`.

---

## Step 17 — Shared memory ✅

### The idea

Every process has its own memory, so processes cannot see the data of other processes. Sometimes they must: for example, one process makes data and another one uses it. **Shared memory** lets two processes use the same memory.

With paging, this is simple: the page tables of both processes point at the same frames. What one process writes, the other one reads, without a copy. The processes still need locks or events to work together safely.

A shared region is easy to use only if it has the same address for every process, or if the processes agree how to find it.

### How avmOS shows it

- `SharedMemory` has 10 regions of 10000 bytes, in memory of the OS. They start as zeros and keep their data for the whole run, also after the writer has ended.
- `mapsharedmem` puts the frames of the region into the page table of the process, marked as shared. Region n has the same address in every process. Region 1 is at 1073741824 (1 GiB).
- An address so high needs a **two-level page table**: a directory of small tables of 1024 pages, made only for the parts of the address space that are used.
- A process can use only a region that it has mapped, and only its 10000 bytes.

### Try it

`scott11.txt` writes 99 four times into region 1, with lock 1, and then signals event 1. `scott12.txt` waits for the event and reads the region:

```
$ avmOS 65536 $S/scott11.txt $S/scott12.txt
[p1] r2 = 1073741824
[p2] r2 = 1073741824
[p1] exited after 19 clock cycles, 1 context switches, 0 page faults
[p2] [1073741824] = 99
[p2] [1073741828] = 99
[p2] [1073741832] = 99
[p2] [1073741836] = 99
[p2] exited after 14 clock cycles, 1 context switches, 0 page faults
```

```
$ avmOS --memory-map 65536 $S/scott11.txt $S/scott12.txt | grep shared
[p1] shared region 1 mapped at 1073741824..1073751824
[p2] shared region 1 mapped at 1073741824..1073751824
```

Both processes see region 1 at the same address. p2 reads what p1 wrote.

### In real computers

POSIX systems have `shm_open` and `mmap` for shared memory, and System V has `shmget`. The code of programs and libraries is shared in the same way: many processes use the same frames for the same library. A 32-bit x86 uses a page table with two levels for the same reason as avmOS: most of an address space is empty.

### Questions to think about

1. Why do `scott11` and `scott12` need an event, if they share memory?
2. Why must a shared region start at the start of a page?
3. How many entries would a one-level page table need to reach 1 GiB with pages of 4 bytes?

---

## Step 18 — Tracing ✅

### The idea

An operating system makes many decisions that a program does not see: who runs, who waits, which page goes out. To understand a system, you must be able to watch it. A **trace** prints every step.

### How avmOS shows it

- `--trace` prints every instruction before it runs, and every decision of the OS. Each line starts with the clock cycle `t`.
- The CPU reports each instruction to a `Tracer`. The kernel prints its decisions as `os:` lines: who runs, sleeps, wakes up, waits, gets a lock or changes its priority, and every page fault.
- An instruction that causes a page fault is printed again when it runs again.

### Try it

```
$ avmOS --trace 16384 $T/trace-demo.txt
t=0 os: run p1
t=1 p1 0000: movi r1, $3
t=2 p1 0009: sleep r1
t=2 os: p1 sleeps until t=5
t=2 os: run p0 (idle)
t=3 p0 0000: movi r4, $0
t=4 p0 0009: setpriority r4
t=5 p0 000e: movi r1, $20
t=5 os: p1 wakes up
t=5 os: run p1
t=6 p1 000e: printr r1
[p1] r1 = 3
t=7 p1 0013: exit
[p1] exited after 4 clock cycles, 1 context switches, 0 page faults
```

p1 sleeps at t=2 until t=5. The idle process runs meanwhile. After the instruction at t=5, p1 wakes up, takes the CPU from the idle process, prints and ends.

### In real computers

On Linux, `strace` shows every system call of a program, and `perf` shows where the time goes. A debugger such as `gdb` can run a program one instruction at a time. x86 CPUs help with a **trap flag**: when it is set, the CPU stops after every instruction and calls the debugger.

### Questions to think about

1. Which decisions of the OS can a program see, and which can it not see?
2. Why does a trace make a system slower?
3. Run `--trace` with two programs that use a lock. Find the context switch that the lock causes.

---

## Words used

- **Address space**: the memory a process can use, numbered from 0.
- **Assembler**: a program that turns assembly text into machine code.
- **Clock cycle**: one step of the machine's clock. Here, every instruction takes one.
- **Context switch**: the OS saves the context of the running process in its PCB and loads the context of another process.
- **Deadlock**: processes wait for each other, so none of them can ever go on.
- **Demand paging**: a page comes into RAM only when the program uses it.
- **Dirty bit**: a bit that says that a page was written since it came into RAM.
- **eip**: the instruction pointer. It holds the address of the next instruction.
- **Endianness**: the order of the bytes of a number in memory. Little-endian stores the smallest byte first.
- **Event**: a flag that one process signals and other processes wait for.
- **Fault**: the program did something impossible. The OS ends it.
- **Flag**: one bit that records a result, such as "equal" (`ZF`).
- **Frame**: a piece of RAM that holds one page.
- **Golden test**: a test that compares all output with a file written by hand.
- **Heap**: the memory that a program asks for while it runs.
- **Idle process**: the process that runs when no other process can.
- **Lock**: an object that only one process can own at a time. It gives mutual exclusion. Also called a mutex.
- **Opcode**: the number that says which instruction this is.
- **Operand**: a value an instruction works on: a register or a constant.
- **Page**: a piece of virtual memory of a fixed size.
- **Page fault**: an access to a page that is not in RAM. The OS brings the page in and runs the instruction again.
- **Page table**: the table that says which frame holds each page of a process.
- **PCB**: process control block. The OS record of one process.
- **Preemption**: the OS takes the CPU from a process that did not give it up.
- **Priority inheritance**: a lock owner runs with the priority of its most important waiter.
- **Priority inversion**: an important process waits for a less important one.
- **Quantum**: the longest turn a process gets on the CPU before another process can run.
- **Referenced bit**: a bit that says that a page was used recently.
- **Register**: a small, fast storage place inside the CPU.
- **Scheduler**: the part of the OS that chooses which process runs next.
- **Segmentation fault**: a fault caused by an access to memory the process does not own.
- **Shared memory**: memory that two or more processes use together.
- **sp**: the stack pointer. It is register `r10`.
- **Swap file**: the file on the disk that holds the pages that are not in RAM.
- **Thrashing**: the system spends most of its time with page faults.
- **TLB**: a cache in the CPU for recent address translations.
- **Trap**: a request from a program to the OS.
- **Two's complement**: the way to store negative whole numbers in binary.

## Further reading

- *Operating Systems: Three Easy Pieces* by Remzi and Andrea Arpaci-Dusseau. It is free online.
- *Computer Systems: A Programmer's Perspective* by Randal Bryant and David O'Hallaron.
- Gynvael Coldwind, *Zrozumieć programowanie* (in Polish). The `ReadMe.md` names it as the starting point of this project.
