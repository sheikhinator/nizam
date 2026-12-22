// Orbit's file layer for the core (libretro VFS v4). Ordinary paths go straight to the
// phone's file system. A game picked from a folder through Android's file picker can't be
// opened again by path (the folder belongs to another app), so the app opens it once and
// hands the open file here; the core then reads it under a made-up path.
#pragma once
#include <string>
#include "libretro.h"

namespace play { namespace vfs {

/** From now on `path` means the already-open file `fd` (read only). The fd is kept. */
void addOpenFile(const std::string& path, int fd);
/** True if `path` is one of the files handed over with addOpenFile. */
bool isOpenFile(const std::string& path);
/** The table the core uses. */
const retro_vfs_interface* table();
constexpr unsigned kVersion = 4;

}}  // namespace play::vfs
