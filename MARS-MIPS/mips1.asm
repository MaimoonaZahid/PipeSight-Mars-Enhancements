.data
message: .asciiz "Hello World"

.text
.globl main

main:
    li $v0, 4          # syscall for print string
    la $a0, message    # load address of string
    syscall

    li $v0, 10         # syscall for exit
    syscall