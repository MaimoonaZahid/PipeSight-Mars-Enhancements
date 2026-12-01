.data
values: .word 3, 5, 7, 9
.text
main:
    la $t0, values
    li $t1, 4
    move $t2, $zero
loop:
    lw $t3, 0($t0)
    addi $t0, $t0, 4
    addi $t1, $t1, -1
    add $t2, $t2, $t3
    bne $t1, $zero, loop
    nop
    li $v0, 10
    syscall
