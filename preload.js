const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('aegisNative', {
  platform: process.platform === 'win32' ? 'windows' : (process.platform === 'darwin' ? 'mac' : 'linux'),
  getInfo: () => ipcRenderer.invoke('aegis:get-info'),
  openExternal: (url) => ipcRenderer.invoke('aegis:open-external', url),
  downloadAndInstallUpdate: (url, version) => ipcRenderer.invoke('aegis:install-update', { url, version }),
  notify: (title, body, targetTab) => ipcRenderer.invoke('aegis:notify', { title, body, targetTab }),
  saveSessionBackup: (jsonStr) => ipcRenderer.invoke('aegis:save-session-backup', jsonStr),
  loadSessionBackup: () => ipcRenderer.invoke('aegis:load-session-backup'),
  applyOtaUpdate: (manifestUrl, expectedVersion) => ipcRenderer.invoke('aegis:apply-ota-update', { manifestUrl, expectedVersion }),
  confirmOtaHealthy: (version) => ipcRenderer.invoke('aegis:confirm-ota-healthy', version),
  onNotificationClick: (callback) => {
    if (typeof callback !== 'function') return;
    ipcRenderer.removeAllListeners('aegis:notification-click');
    ipcRenderer.on('aegis:notification-click', (_event, tab) => callback(tab));
  },
  onUpdateProgress: (callback) => {
    if (typeof callback !== 'function') return;
    ipcRenderer.removeAllListeners('aegis:update-progress');
    ipcRenderer.on('aegis:update-progress', (_event, payload) => callback(payload));
  },
});
