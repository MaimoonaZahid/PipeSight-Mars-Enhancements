# Load-use hazard example
.data
val: .word 42
.text
main:
    la $t1, val
    lw $t0, 0($t1)
    add $t2, $t0, $t0
    add $t3, $t2, $t2
    addi $v0,$zero,10
    syscall
