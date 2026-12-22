#include "vfs.h"
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <map>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>

struct retro_vfs_file_handle {
    int fd = -1;
    bool shared = false;     // a handed-over file: read with pread at our own position
    int64_t pos = 0;
    std::string path;
};

struct retro_vfs_dir_handle {
    DIR* dir = nullptr;
    dirent* entry = nullptr;
    std::string path;
    bool hidden = false;
};

namespace play { namespace vfs {
namespace {

std::mutex g_lock;
std::map<std::string, int> g_open;   // made-up path -> open file

int openFileFor(const char* path) {
    if (!path) return -1;
    std::lock_guard<std::mutex> l(g_lock);
    auto it = g_open.find(path);
    return it == g_open.end() ? -1 : it->second;
}

const char* getPath(retro_vfs_file_handle* h) { return h ? h->path.c_str() : nullptr; }

retro_vfs_file_handle* open(const char* path, unsigned mode, unsigned) {
    if (!path || !*path) return nullptr;
    int shared = openFileFor(path);
    if (shared >= 0) {
        if (mode != RETRO_VFS_FILE_ACCESS_READ) { errno = EACCES; return nullptr; }
        auto* h = new retro_vfs_file_handle();
        h->fd = shared; h->shared = true; h->path = path;
        return h;
    }
    int flags = 0;
    switch (mode & 3) {
    case RETRO_VFS_FILE_ACCESS_READ: flags = O_RDONLY; break;
    case RETRO_VFS_FILE_ACCESS_WRITE: flags = O_WRONLY | O_CREAT | O_TRUNC; break;
    case RETRO_VFS_FILE_ACCESS_READ_WRITE: flags = O_RDWR | O_CREAT | O_TRUNC; break;
    default: return nullptr;
    }
    if (mode & RETRO_VFS_FILE_ACCESS_UPDATE_EXISTING) {
        flags &= ~O_TRUNC;
        if ((mode & 3) == RETRO_VFS_FILE_ACCESS_WRITE) flags = (flags & ~O_WRONLY) | O_RDWR;
    }
    int fd = ::open(path, flags | O_CLOEXEC, 0644);
    if (fd < 0) return nullptr;
    struct stat st;
    if (fstat(fd, &st) == 0 && S_ISDIR(st.st_mode)) { ::close(fd); errno = EISDIR; return nullptr; }
    auto* h = new retro_vfs_file_handle();
    h->fd = fd; h->path = path;
    return h;
}

int close(retro_vfs_file_handle* h) {
    if (!h) return -1;
    if (!h->shared && h->fd >= 0) ::close(h->fd);
    delete h;
    return 0;
}

int64_t size(retro_vfs_file_handle* h) {
    if (!h) return -1;
    struct stat st;
    if (fstat(h->fd, &st) != 0) return -1;
    return (int64_t)st.st_size;
}

int64_t tell(retro_vfs_file_handle* h) {
    if (!h) return -1;
    if (h->shared) return h->pos;
    return (int64_t)lseek(h->fd, 0, SEEK_CUR);
}

// Like RetroArch's own file layer (and fseek): 0 when it worked, -1 when not. The core counts on that.
int64_t seek(retro_vfs_file_handle* h, int64_t offset, int where) {
    if (!h) return -1;
    int w = where == RETRO_VFS_SEEK_POSITION_CURRENT ? SEEK_CUR : where == RETRO_VFS_SEEK_POSITION_END ? SEEK_END : SEEK_SET;
    if (!h->shared) return lseek(h->fd, (off_t)offset, w) < 0 ? -1 : 0;
    int64_t base = w == SEEK_SET ? 0 : w == SEEK_CUR ? h->pos : size(h);
    if (base < 0 || base + offset < 0) return -1;
    h->pos = base + offset;
    return 0;
}

int64_t read(retro_vfs_file_handle* h, void* buf, uint64_t len) {
    if (!h || (!buf && len)) return -1;
    if (!h->shared) {
        ssize_t n;
        do { n = ::read(h->fd, buf, (size_t)len); } while (n < 0 && errno == EINTR);
        return n;
    }
    uint64_t done = 0;
    while (done < len) {
        ssize_t n = pread(h->fd, (char*)buf + done, (size_t)(len - done), (off_t)(h->pos + done));
        if (n < 0) { if (errno == EINTR) continue; return done ? (int64_t)done : -1; }
        if (n == 0) break;
        done += (uint64_t)n;
    }
    h->pos += (int64_t)done;
    return (int64_t)done;
}

int64_t write(retro_vfs_file_handle* h, const void* buf, uint64_t len) {
    if (!h || h->shared) return -1;
    uint64_t done = 0;
    while (done < len) {
        ssize_t n = ::write(h->fd, (const char*)buf + done, (size_t)(len - done));
        if (n < 0) { if (errno == EINTR) continue; return done ? (int64_t)done : -1; }
        done += (uint64_t)n;
    }
    return (int64_t)done;
}

int flush(retro_vfs_file_handle* h) { return h ? 0 : -1; }

int remove(const char* path) {
    if (!path || openFileFor(path) >= 0) return -1;
    return ::remove(path) == 0 ? 0 : -1;
}

int rename(const char* from, const char* to) {
    if (!from || !to || openFileFor(from) >= 0) return -1;
    return ::rename(from, to) == 0 ? 0 : -1;
}

int64_t truncate(retro_vfs_file_handle* h, int64_t len) {
    if (!h || h->shared) return -1;
    return ftruncate(h->fd, (off_t)len) == 0 ? 0 : -1;
}

int statPath64(const char* path, int64_t* sz) {
    if (!path || !*path) return 0;
    struct stat st;
    int shared = openFileFor(path);
    if (shared >= 0 ? fstat(shared, &st) != 0 : ::stat(path, &st) != 0) return 0;
    if (sz) *sz = (int64_t)st.st_size;
    int r = RETRO_VFS_STAT_IS_VALID;
    if (S_ISDIR(st.st_mode)) r |= RETRO_VFS_STAT_IS_DIRECTORY;
    if (S_ISCHR(st.st_mode)) r |= RETRO_VFS_STAT_IS_CHARACTER_SPECIAL;
    return r;
}

int statPath(const char* path, int32_t* sz) {
    int64_t big = 0;
    int r = statPath64(path, sz ? &big : nullptr);
    if (sz && r) *sz = big > 0x7fffffffLL ? 0x7fffffff : (int32_t)big;
    return r;
}

int mkdirPath(const char* dir) {
    if (!dir) return -1;
    if (::mkdir(dir, 0755) == 0) return 0;
    if (errno == EEXIST) {
        struct stat st;
        if (::stat(dir, &st) == 0 && S_ISDIR(st.st_mode)) return -2;
    }
    return -1;
}

retro_vfs_dir_handle* opendirPath(const char* dir, bool hidden) {
    if (!dir) return nullptr;
    DIR* d = ::opendir(dir);
    if (!d) return nullptr;
    auto* h = new retro_vfs_dir_handle();
    h->dir = d; h->path = dir; h->hidden = hidden;
    return h;
}

bool readdirNext(retro_vfs_dir_handle* h) {
    if (!h) return false;
    for (;;) {
        h->entry = ::readdir(h->dir);
        if (!h->entry) return false;
        if (!h->hidden && h->entry->d_name[0] == '.') continue;
        return true;
    }
}

const char* direntName(retro_vfs_dir_handle* h) { return h && h->entry ? h->entry->d_name : nullptr; }

bool direntIsDir(retro_vfs_dir_handle* h) {
    if (!h || !h->entry) return false;
    if (h->entry->d_type == DT_DIR) return true;
    if (h->entry->d_type != DT_UNKNOWN && h->entry->d_type != DT_LNK) return false;
    std::string full = h->path + "/" + h->entry->d_name;
    struct stat st;
    return ::stat(full.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
}

int closedirHandle(retro_vfs_dir_handle* h) {
    if (!h) return -1;
    if (h->dir) ::closedir(h->dir);
    delete h;
    return 0;
}

retro_vfs_interface makeTable() {
    retro_vfs_interface t;
    memset(&t, 0, sizeof t);
    t.get_path = getPath;
    t.open = open;
    t.close = close;
    t.size = size;
    t.tell = tell;
    t.seek = seek;
    t.read = read;
    t.write = write;
    t.flush = flush;
    t.remove = remove;
    t.rename = rename;
    t.truncate = truncate;
    t.stat = statPath;
    t.mkdir = mkdirPath;
    t.opendir = opendirPath;
    t.readdir = readdirNext;
    t.dirent_get_name = direntName;
    t.dirent_is_dir = direntIsDir;
    t.closedir = closedirHandle;
    t.stat_64 = statPath64;
    return t;
}

}  // namespace

void addOpenFile(const std::string& path, int fd) {
    std::lock_guard<std::mutex> l(g_lock);
    g_open[path] = fd;
}

bool isOpenFile(const std::string& path) { return openFileFor(path.c_str()) >= 0; }

const retro_vfs_interface* table() {
    static const retro_vfs_interface t = makeTable();
    return &t;
}

}}  // namespace play::vfs
