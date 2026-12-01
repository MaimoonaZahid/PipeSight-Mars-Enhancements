.text
addi $t0, $zero, 0
bne $t0, $zero, target
addi $v0, $zero, 10
syscall
target:
addi $t1, $zero, 1
