// Unpacks the official PSP system software update (EBOOT.PBP) on the device.
// The user's own file is read; nothing from Sony ships with the app.
#pragma once
#include <string>
namespace orbit {
struct FirmwareResult {
    bool ok = false;
    std::string version;     // e.g. "6.61"
    std::string error;
    int files = 0;           // files written under <out>/F0 (flash0) and <out>/F1
};
// Reads `pbpPath`, decrypts its update archive, writes flash0 to <outDir>/F0.
FirmwareResult unpackFirmware(const std::string& pbpPath, const std::string& outDir);
}
