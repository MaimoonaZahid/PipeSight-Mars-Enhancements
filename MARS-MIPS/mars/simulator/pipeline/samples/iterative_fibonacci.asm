.text
main:
    li $t0, 0
    li $t1, 1
    li $t2, 8
loop:
    add $t3, $t0, $t1
    move $t0, $t1
    move $t1, $t3
    addi $t2, $t2, -1
    bne $t2, $zero, loop
    nop
    li $v0, 10
    syscall
