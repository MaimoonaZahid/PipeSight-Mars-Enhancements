# Control hazard example
.text
main:
    addi $t0,$zero,0
    beq $t0,$zero, target
    addi $t1,$zero,1
target:
    addi $t2,$zero,2
    addi $v0,$zero,10
    syscall
