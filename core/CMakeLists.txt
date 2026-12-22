cmake_minimum_required(VERSION 3.18)
project(orbitcore C CXX)
set(CMAKE_CXX_STANDARD 17)
file(GLOB KIRK fw/pspdecrypt/libkirk/*.c)
add_library(orbitcore STATIC
  cpu/allegrex.cpp mem/bus.cpp hw/devices.cpp boot/elf.cpp boot/system.cpp fw/firmware.cpp
  fw/compat/compat.c
  fw/pspdecrypt/PrxDecrypter.cpp fw/pspdecrypt/PsarDecrypter.cpp fw/pspdecrypt/common.cpp
  fw/pspdecrypt/ipl_decrypt.cpp fw/pspdecrypt/pspdecrypt_lib.cpp fw/pspdecrypt/kl4e.c
  fw/pspdecrypt/libLZR.c fw/pspdecrypt/syscon_ipl_keys.c ${KIRK})
target_include_directories(orbitcore PRIVATE fw/compat fw/pspdecrypt fw/pspdecrypt/libkirk)
target_compile_options(orbitcore PRIVATE -O2 -w)
find_package(ZLIB REQUIRED)
target_link_libraries(orbitcore PUBLIC ZLIB::ZLIB)
