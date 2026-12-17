const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('aegisNative', {
  platform: process.platform === 'win32' ? 'windows' : (process.platform === 'darwin' ? 'mac' : 'linux'),
  getInfo: () => ipcRenderer.invoke('aegis:get-info'),
  openExternal: (url) => ipcRenderer.invoke('aegis:open-external', url),
  downloadAndInstallUpdate: (url, version) => ipcRenderer.invoke('aegis:install-update', { url, version }),
  onUpdateProgress: (callback) => {
    if (typeof callback !== 'function') return;
    ipcRenderer.removeAllListeners('aegis:update-progress');
    ipcRenderer.on('aegis:update-progress', (_event, payload) => callback(payload));
  },
});
