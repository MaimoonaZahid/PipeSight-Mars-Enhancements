.text
jal function
addi $t1, $zero, 1
addi $v0, $zero, 10
syscall
function:
addi $t2, $zero, 1
jr $ra
nop
