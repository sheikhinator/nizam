#include "firmware.h"
#include "pspdecrypt/PsarDecrypter.h"
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dirent.h>
#include <pthread.h>
#include <sys/stat.h>
#include <vector>

namespace orbit {

static int countFiles(const std::string& dir) {
    DIR* d = opendir(dir.c_str()); if (!d) return 0;
    int n = 0; struct dirent* e;
    while ((e = readdir(d))) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        std::string p = dir + "/" + e->d_name; struct stat st;
        if (stat(p.c_str(), &st) == 0) n += S_ISDIR(st.st_mode) ? countFiles(p) : 1;
    }
    closedir(d); return n;
}

static FirmwareResult unpackImpl(const std::string& pbpPath, const std::string& outDir) {
    FirmwareResult res;
    FILE* fp = fopen(pbpPath.c_str(), "rb");
    if (!fp) { res.error = "Couldn't open the file."; return res; }
    fseek(fp, 0, SEEK_END); long size = ftell(fp); fseek(fp, 0, SEEK_SET);
    if (size < 0x28 || size > 200L * 1024 * 1024) { fclose(fp); res.error = "This doesn't look like a PSP update file."; return res; }
    std::vector<unsigned char> data((size_t)size);
    if (fread(data.data(), 1, (size_t)size, fp) != (size_t)size) { fclose(fp); res.error = "Couldn't read the file."; return res; }
    fclose(fp);

    if (memcmp(data.data(), "\0PBP", 4) != 0) { res.error = "This isn't an EBOOT.PBP file."; return res; }
    uint32_t psarOff; memcpy(&psarOff, &data[0x24], 4);
    if (psarOff >= (uint32_t)size || memcmp(&data[psarOff], "PSAR", 4) != 0) {
        res.error = "This PBP has no system update inside. Pick the official update file.";
        return res;
    }
    mkdir(outDir.c_str(), 0777);
    int rc = pspDecryptPSAR(&data[psarOff], (uint32_t)(size - psarOff), outDir, false, nullptr, 0, false, false, false);
    if (rc != 0) { res.error = "Decrypting the update failed."; return res; }
    res.files = countFiles(outDir + "/F0") + countFiles(outDir + "/F1");
    if (res.files == 0) { res.error = "No system files came out of the update."; return res; }
    // flash0:/vsh/etc/version.txt holds "release:6.61:" on real firmware.
    FILE* v = fopen((outDir + "/F0/vsh/etc/version.txt").c_str(), "rb");
    if (v) {
        char buf[256] = {0}; fread(buf, 1, sizeof buf - 1, v); fclose(v);
        const char* p = strstr(buf, "release:");
        if (p) { p += 8; const char* e = strchr(p, ':'); res.version.assign(p, e ? (size_t)(e - p) : strlen(p)); }
    }
    res.ok = true;
    return res;
}

// The decrypter keeps about 2 MB of buffers on its stack (the boot-loader part), more than an
// Android app thread has. Run it on its own thread with a roomy 64 MB stack.
namespace {
struct Job { const std::string* in; const std::string* out; FirmwareResult res; };
void* runJob(void* p) { Job* j = (Job*)p; j->res = unpackImpl(*j->in, *j->out); return nullptr; }
}

FirmwareResult unpackFirmware(const std::string& pbpPath, const std::string& outDir) {
    Job job{&pbpPath, &outDir, {}};
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 64u << 20);
    pthread_t t;
    if (pthread_create(&t, &attr, runJob, &job) != 0) {
        pthread_attr_destroy(&attr);
        job.res.error = "Couldn't start the unpacker.";
        return job.res;
    }
    pthread_join(t, nullptr);
    pthread_attr_destroy(&attr);
    return job.res;
}

} // namespace orbit
