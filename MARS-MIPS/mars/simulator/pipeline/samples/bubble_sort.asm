.data
values: .word 4, 1, 3, 2
.text
main:
    la $t0, values
    li $t1, 3
outer:
    move $t2, $t0
    li $t3, 3
inner:
    lw $t4, 0($t2)
    lw $t5, 4($t2)
    slt $t6, $t5, $t4
    beq $t6, $zero, skip
    nop
    sw $t5, 0($t2)
    sw $t4, 4($t2)
skip:
    addi $t2, $t2, 4
    addi $t3, $t3, -1
    bne $t3, $zero, inner
    nop
    addi $t1, $t1, -1
    bne $t1, $zero, outer
    nop
    li $v0, 10
    syscall
