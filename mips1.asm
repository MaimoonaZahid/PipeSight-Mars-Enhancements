
.data
    value: .word 50

.text
.globl main

main:
    la $s0, value

    # Load instruction
    lw $t0, 0($s0)

    # Load-use hazard
    add $t1, $t0, $t0

    # RAW dependency
    sub $t2, $t1, $t0

    # RAW dependency
    add $t3, $t2, $t1

    # Another dependency
    mul $t4, $t3, $t0

    # Exit
    li $v0, 10
    syscall
