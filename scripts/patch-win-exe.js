const fs = require('fs');
const path = require('path');

/**
 * Pure-JS PE resource editor hook so Windows .exe builds get the custom icon
 * and version metadata on Linux without requiring Wine.
 */
exports.default = async function afterPack(context) {
  if (context.electronPlatformName !== 'win32') return;

  const ResEdit = require('resedit');
  const exeName = `${context.packager.appInfo.productFilename}.exe`;
  const exePath = path.join(context.appOutDir, exeName);
  const icoPath = path.join(context.packager.projectDir, 'build', 'icon.ico');

  if (!fs.existsSync(exePath) || !fs.existsSync(icoPath)) {
    console.warn('[patch-win-exe] Missing exe or ico:', { exePath, icoPath });
    return;
  }

  console.log(`[patch-win-exe] Patching icon and metadata into ${exePath}`);
  const data = fs.readFileSync(exePath);
  const exe = ResEdit.NtExecutable.from(data, { ignoreCert: true });
  const res = ResEdit.NtExecutableResource.from(exe);

  // Replace icon group (ID 1 is Electron's default icon group)
  const iconFile = ResEdit.Data.IconFile.from(fs.readFileSync(icoPath));
  ResEdit.Resource.IconGroupEntry.replaceIconsForResource(
    res.entries,
    1,
    1033,
    iconFile.icons.map((item) => item.data)
  );

  // Update version info strings
  const viList = ResEdit.Resource.VersionInfo.fromEntries(res.entries);
  if (viList.length > 0) {
    const vi = viList[0];
    const versionParts = context.packager.appInfo.version.split('.').map(Number);
    while (versionParts.length < 4) versionParts.push(0);
    vi.setFileVersion(versionParts[0], versionParts[1], versionParts[2], versionParts[3], 1033);
    vi.setProductVersion(versionParts[0], versionParts[1], versionParts[2], versionParts[3], 1033);
    vi.setStringValues(
      { lang: 1033, codepage: 1200 },
      {
        FileDescription: 'Aegis System — Árvore de Habilidades Circular',
        ProductName: 'Aegis System',
        CompanyName: 'Aegis System',
        OriginalFilename: exeName,
        InternalName: 'aegis',
      }
    );
    vi.outputToResourceEntries(res.entries);
  }

  res.outputResource(exe);
  const newBinary = exe.generate();
  fs.writeFileSync(exePath, Buffer.from(newBinary));
  console.log('[patch-win-exe] Successfully patched Windows executable.');
};
