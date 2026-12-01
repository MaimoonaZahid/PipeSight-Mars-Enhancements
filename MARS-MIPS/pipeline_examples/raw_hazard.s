# RAW hazard example
addi $t0,$zero,5
add $t1,$t0,$t0
add $t2,$t1,$t1

# simple program end
addi $v0,$zero,10
syscall
