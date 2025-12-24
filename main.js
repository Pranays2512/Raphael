const { app, BrowserWindow, ipcMain } = require('electron');
const path = require('path');

let win;

function createWindow() {
  win = new BrowserWindow({
    width: 800,
    height: 600,
    transparent: true,
    frame: false,
    resizable: false,
    alwaysOnTop: true,
    hasShadow: false,
    backgroundColor: '#00000000',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      nodeIntegration: false,
      contextIsolation: true
    }
  });

  win.loadFile('index.html');

  // IMPORTANT: maximize, NOT fullscreen
  win.maximize();

  // Click-through by default
  win.setIgnoreMouseEvents(true, { forward: true });
  win.setAlwaysOnTop(true, 'screen-saver');
}

ipcMain.on('enable-mouse', () => {
  win.setIgnoreMouseEvents(false);
});

ipcMain.on('disable-mouse', () => {
  win.setIgnoreMouseEvents(true, { forward: true });
});

app.whenReady().then(createWindow);
