# Stand-in sysmem for the boot test: records a room for loadcore in the thread
# config (block + 88 -> config, config + 40 = 0x88800000) and returns 0.
    .set noreorder
    .globl _start
_start:
    lw    $t1, 88($a1)
    lui   $t0, 0x8880
    sw    $t0, 40($t1)
    jr    $ra
    move  $v0, $zero
