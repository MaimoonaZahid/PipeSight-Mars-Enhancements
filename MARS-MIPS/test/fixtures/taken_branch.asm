.text
addi $t0, $zero, 1
beq $t0, $t0, target
addi $t1, $zero, 1
target:
addi $v0, $zero, 10
syscall
