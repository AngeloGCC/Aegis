const { app, BrowserWindow, Menu, protocol, net, shell, ipcMain, Notification } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const https = require('https');
const { spawn } = require('child_process');
const { pathToFileURL } = require('url');

// Keep userData path permanently pinned to 'AEGIS' across app rebrands/updates
// so users NEVER lose localStorage saves or cloud login session after updating!
const hasCustomUserDataArg = process.argv.some((arg) => String(arg).startsWith('--user-data-dir'));
if (!hasCustomUserDataArg) {
  try {
    app.setPath('userData', path.join(app.getPath('appData'), 'AEGIS'));
  } catch (_) {}
}

function getSessionBackupPath() {
  return path.join(app.getPath('userData'), 'aegis-session-backup.json');
}

// Register custom scheme before app is ready so localStorage origin is stable
// even when launched from a Windows portable .exe or Linux package.
protocol.registerSchemesAsPrivileged([
  {
    scheme: 'aegis',
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      corsEnabled: true,
      stream: true,
    },
  },
]);

if (process.platform === 'win32') {
  app.setAppUserModelId('com.aegis.rpg');
}

let mainWindow = null;

function sendUpdateProgress(payload) {
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('aegis:update-progress', payload);
  }
}

function downloadFileWithProgress(urlStr, destPath, onProgress, redirectsLeft = 8) {
  return new Promise((resolve, reject) => {
    if (!urlStr || !urlStr.startsWith('https://')) {
      return reject(new Error('URL de atualização inválida (precisa ser HTTPS).'));
    }
    const req = https.get(urlStr, { headers: { 'User-Agent': 'AegisSystem-Updater/3.4.2' } }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume();
        if (redirectsLeft <= 0) return reject(new Error('Muitos redirecionamentos no download.'));
        const nextUrl = new URL(res.headers.location, urlStr).toString();
        return downloadFileWithProgress(nextUrl, destPath, onProgress, redirectsLeft - 1)
          .then(resolve)
          .catch(reject);
      }
      if (res.statusCode !== 200) {
        res.resume();
        return reject(new Error(`Servidor retornou HTTP ${res.statusCode}`));
      }

      const total = parseInt(res.headers['content-length'] || '0', 10) || 0;
      let received = 0;
      let lastPct = -1;

      const out = fs.createWriteStream(destPath);
      res.on('data', (chunk) => {
        received += chunk.length;
        if (total > 0) {
          const pct = Math.min(99, Math.round((received / total) * 100));
          if (pct !== lastPct) {
            lastPct = pct;
            onProgress(pct, `Baixando atualização... ${pct}%`);
          }
        } else {
          const mb = (received / (1024 * 1024)).toFixed(1);
          onProgress(50, `Baixando atualização... ${mb} MB`);
        }
      });

      res.pipe(out);
      out.on('finish', () => {
        out.close(() => resolve(destPath));
      });
      out.on('error', (err) => {
        try { fs.unlinkSync(destPath); } catch (_) {}
        reject(err);
      });
    });

    req.on('error', (err) => {
      try { fs.unlinkSync(destPath); } catch (_) {}
      reject(err);
    });
    req.setTimeout(30000, () => {
      req.destroy(new Error('Tempo esgotado ao baixar atualização.'));
    });
  });
}

function registerIpcHandlers() {
  ipcMain.handle('aegis:get-info', () => ({
    platform: process.platform === 'win32' ? 'windows' : (process.platform === 'darwin' ? 'mac' : 'linux'),
    appVersion: app.getVersion(),
    deviceLabel: `${os.hostname()} (${process.platform === 'win32' ? 'Windows' : 'Linux'})`,
  }));

  ipcMain.handle('aegis:open-external', (_ev, url) => {
    if (typeof url === 'string' && (url.startsWith('https://') || url.startsWith('http://'))) {
      return shell.openExternal(url);
    }
    return false;
  });

  ipcMain.handle('aegis:save-session-backup', (_ev, payload) => {
    try {
      const p = getSessionBackupPath();
      if (!payload) {
        if (fs.existsSync(p)) fs.unlinkSync(p);
        return true;
      }
      fs.mkdirSync(path.dirname(p), { recursive: true });
      fs.writeFileSync(p, String(payload), 'utf8');
      return true;
    } catch (_) {
      return false;
    }
  });

  ipcMain.handle('aegis:load-session-backup', () => {
    try {
      const p = getSessionBackupPath();
      if (fs.existsSync(p)) {
        return fs.readFileSync(p, 'utf8');
      }
    } catch (_) {}
    return '';
  });

  ipcMain.handle('aegis:notify', (_ev, { title, body, targetTab }) => {
    try {
      if (!Notification.isSupported()) return false;
      const n = new Notification({
        title: String(title || 'AEGIS'),
        body: String(body || ''),
        icon: path.join(__dirname, 'build', 'icon.png'),
      });
      n.on('click', () => {
        if (mainWindow && !mainWindow.isDestroyed()) {
          if (mainWindow.isMinimized()) mainWindow.restore();
          mainWindow.show();
          mainWindow.focus();
          if (targetTab) {
            mainWindow.webContents.send('aegis:notification-click', String(targetTab));
          }
        }
      });
      n.show();
      return true;
    } catch (_) {
      return false;
    }
  });

  ipcMain.handle('aegis:install-update', async (_ev, { url, version }) => {
    try {
      const safeVer = String(version || 'latest').replace(/[^0-9A-Za-z._-]/g, '');
      const cleanUrlPath = new URL(url).pathname;
      const ext = cleanUrlPath.endsWith('.tar.gz')
        ? '.tar.gz'
        : path.extname(cleanUrlPath) || (process.platform === 'win32' ? '.exe' : '.tar.gz');
      const fileName = `AEGIS-Update-${safeVer}${ext}`;
      const targetDir = process.platform === 'linux' && (ext === '.deb' || ext === '.pacman')
        ? app.getPath('downloads')
        : os.tmpdir();
      const destPath = path.join(targetDir, fileName);

      sendUpdateProgress({ percent: 2, status: 'Conectando ao servidor de atualização...' });
      await downloadFileWithProgress(url, destPath, (percent, status) => {
        sendUpdateProgress({ percent, status });
      });

      if (process.platform === 'win32' && ext.toLowerCase() === '.exe') {
        sendUpdateProgress({ percent: 100, status: 'Abrindo instalador da nova versão...', done: true });
        const child = spawn(destPath, [], { detached: true, stdio: 'ignore' });
        child.unref();
        setTimeout(() => app.quit(), 800);
        return { ok: true, mode: 'windows-installer' };
      }

      if (process.platform === 'linux' && ext === '.tar.gz') {
        sendUpdateProgress({ percent: 95, status: 'Aplicando atualização no Linux...' });
        const extractDir = fs.mkdtempSync(path.join(os.tmpdir(), 'aegis-update-'));
        await new Promise((resolve, reject) => {
          const tar = spawn('tar', ['-xzf', destPath, '-C', extractDir]);
          tar.on('close', (code) => (code === 0 ? resolve() : reject(new Error(`tar exited ${code}`))));
          tar.on('error', reject);
        });
        const installScript = path.join(extractDir, 'AEGIS-Linux', 'instalar.sh');
        if (fs.existsSync(installScript)) {
          await new Promise((resolve, reject) => {
            const sh = spawn('bash', [installScript], { cwd: path.join(extractDir, 'AEGIS-Linux') });
            sh.on('close', (code) => (code === 0 ? resolve() : reject(new Error(`instalar.sh exited ${code}`))));
            sh.on('error', reject);
          });
          sendUpdateProgress({ percent: 100, status: 'Atualizado! Reiniciando o AEGIS...', done: true });
          const localBin = path.join(os.homedir(), '.local', 'bin', 'aegis-rpg');
          if (fs.existsSync(localBin)) {
            const child = spawn(localBin, [], { detached: true, stdio: 'ignore' });
            child.unref();
          } else {
            app.relaunch();
          }
          setTimeout(() => app.quit(), 800);
          return { ok: true, mode: 'linux-self-update' };
        }
      }

      sendUpdateProgress({ percent: 100, status: 'Baixado! Abrindo pasta do instalador...', done: true });
      shell.showItemInFolder(destPath);
      return { ok: true, mode: 'downloaded', path: destPath };
    } catch (err) {
      const msg = err && err.message ? err.message : String(err);
      sendUpdateProgress({ percent: 0, status: `Erro: ${msg}`, error: msg });
      return { ok: false, error: msg };
    }
  });
}

function createWindow() {
  const iconPath = path.join(__dirname, 'build', 'icon.png');

  mainWindow = new BrowserWindow({
    width: 1400,
    height: 900,
    minWidth: 960,
    minHeight: 640,
    title: 'Aegis System — Árvore de Habilidades Circular',
    icon: iconPath,
    backgroundColor: '#020617',
    autoHideMenuBar: true,
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
    },
  });

  mainWindow.once('ready-to-show', () => {
    mainWindow.show();
  });

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('http://') || url.startsWith('https://')) {
      shell.openExternal(url);
      return { action: 'deny' };
    }
    return { action: 'allow' };
  });

  mainWindow.loadURL('aegis://app/index.html');

  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

function buildMenu() {
  const template = [
    {
      label: 'Aegis System',
      submenu: [
        { role: 'reload', label: 'Recarregar' },
        { role: 'togglefullscreen', label: 'Tela Cheia' },
        { type: 'separator' },
        { role: 'zoomIn', label: 'Aumentar Zoom' },
        { role: 'zoomOut', label: 'Diminuir Zoom' },
        { role: 'resetZoom', label: 'Zoom Padrão' },
        { type: 'separator' },
        { role: 'quit', label: 'Sair' },
      ],
    },
    {
      label: 'Editar',
      submenu: [
        { role: 'undo', label: 'Desfazer' },
        { role: 'redo', label: 'Refazer' },
        { type: 'separator' },
        { role: 'cut', label: 'Recortar' },
        { role: 'copy', label: 'Copiar' },
        { role: 'paste', label: 'Colar' },
        { role: 'selectAll', label: 'Selecionar Tudo' },
      ],
    },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.focus();
    }
  });

  app.whenReady().then(() => {
    const srcRoot = path.resolve(__dirname, 'src');

    protocol.handle('aegis', (request) => {
      const url = new URL(request.url);
      let reqPath = decodeURIComponent(url.pathname || '/index.html');
      if (reqPath === '/' || reqPath === '') reqPath = '/index.html';
      const resolved = path.resolve(srcRoot, '.' + reqPath);

      // Guard against directory traversal outside src/
      if (!resolved.startsWith(srcRoot + path.sep) && resolved !== srcRoot) {
        return new Response('Forbidden', { status: 403 });
      }
      return net.fetch(pathToFileURL(resolved).toString());
    });

    registerIpcHandlers();
    buildMenu();
    createWindow();

    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
  });
}
