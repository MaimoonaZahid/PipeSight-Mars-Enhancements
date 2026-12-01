.text
addi $t0, $zero, 5
loop:
addi $t0, $t0, -1
bne $t0, $zero, loop
addi $v0, $zero, 10
syscall
