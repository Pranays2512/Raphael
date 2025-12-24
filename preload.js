const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('overlay', {
  enableMouse: () => ipcRenderer.send('enable-mouse'),
  disableMouse: () => ipcRenderer.send('disable-mouse')
});
