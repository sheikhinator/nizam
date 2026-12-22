#include "firmware.h"
#include "pspdecrypt/PsarDecrypter.h"
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dirent.h>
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

FirmwareResult unpackFirmware(const std::string& pbpPath, const std::string& outDir) {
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

} // namespace orbit
