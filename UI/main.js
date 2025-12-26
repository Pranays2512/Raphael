const { app, BrowserWindow, ipcMain, Menu } = require('electron');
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

  win.loadFile('./public/index.html');

  // IMPORTANT: maximize, NOT fullscreen
  win.maximize();

  // Click-through by default
  win.setIgnoreMouseEvents(true, { forward: true });
  
  // Set always on top but below taskbar level
  win.setAlwaysOnTop(true, 'normal');
}

ipcMain.on('enable-mouse', () => {
  win.setIgnoreMouseEvents(false);
});

ipcMain.on('disable-mouse', () => {
  win.setIgnoreMouseEvents(true, { forward: true });
});

// Set ignore mouse with shape
ipcMain.on('set-mouse-shape', (event, bounds) => {
  if (bounds) {
    // Only the sphere area is interactive
    win.setIgnoreMouseEvents(true, { forward: true });
  } else {
    // Full window is click-through
    win.setIgnoreMouseEvents(true, { forward: true });
  }
});

ipcMain.on('show-context-menu', () => {
  const template = [
    {
      label: 'Close',
      click: () => {
        app.quit();
      }
    },
    {
      label: 'Minimize',
      click: () => {
        win.minimize();
      }
    }
  ];

  const menu = Menu.buildFromTemplate(template);
  menu.popup(win);
});

app.whenReady().then(createWindow);