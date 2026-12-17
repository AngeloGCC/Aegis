const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

function findNsisDir() {
  const cacheRoot = path.join(os.homedir(), '.cache', 'electron-builder');
  if (fs.existsSync(cacheRoot)) {
    const nsisParents = fs
      .readdirSync(cacheRoot)
      .filter((d) => d.startsWith('nsis-3.'))
      .sort()
      .reverse();
    for (const parent of nsisParents) {
      const parentPath = path.join(cacheRoot, parent);
      const entries = fs.readdirSync(parentPath);
      for (const entry of entries) {
        const candidate = path.join(parentPath, entry);
        const makensis = path.join(candidate, 'linux', 'makensis');
        if (fs.existsSync(makensis)) {
          return { nsisDir: candidate, makensis };
        }
      }
    }
  }
  throw new Error('makensis not found in ~/.cache/electron-builder. Run electron-builder once or install nsis.');
}

const projectDir = path.resolve(__dirname, '..');
const scriptPath = path.join(projectDir, 'build', 'setup.nsi');
const { nsisDir, makensis } = findNsisDir();

console.log(`[build-win-installer] Compiling ${scriptPath} with ${makensis}`);
execFileSync(makensis, ['-V3', scriptPath], {
  cwd: path.join(projectDir, 'build'),
  env: { ...process.env, NSISDIR: nsisDir },
  stdio: 'inherit',
});
console.log('[build-win-installer] Created dist/AEGIS-RPG-Setup.exe');
