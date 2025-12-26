const sphere = document.getElementById('sphere');
const closeBtn = document.getElementById('close-btn');

let isDragging = false;
let offsetX = 0;
let offsetY = 0;
let hasMoved = false;

/* Enable mouse only when hovering sphere */
sphere.addEventListener('mouseenter', () => {
  window.overlay.enableMouse();
});

sphere.addEventListener('mouseleave', () => {
  // Always disable mouse when leaving sphere, regardless of expanded state
  window.overlay.disableMouse();
});

/* Center on load */
window.addEventListener('load', () => {
  const size = sphere.offsetWidth;
  sphere.style.left = `${(window.innerWidth - size) / 2}px`;
  sphere.style.top = `${(window.innerHeight - size) / 2}px`;
});

/* Drag start */
sphere.addEventListener('mousedown', (e) => {
  if (e.target.closest('button') || e.target.closest('textarea')) return;

  isDragging = true;
  hasMoved = false;

  const rect = sphere.getBoundingClientRect();
  offsetX = e.clientX - rect.left;
  offsetY = e.clientY - rect.top;
});

/* Drag move */
document.addEventListener('mousemove', (e) => {
  if (!isDragging) return;
  hasMoved = true;

  let x = e.clientX - offsetX;
  let y = e.clientY - offsetY;

  x = Math.max(0, Math.min(x, window.innerWidth - sphere.offsetWidth));
  y = Math.max(0, Math.min(y, window.innerHeight - sphere.offsetHeight));

  sphere.style.left = `${x}px`;
  sphere.style.top = `${y}px`;
});

/* Drag end */
document.addEventListener('mouseup', () => {
  isDragging = false;
});

/* Expand */
sphere.addEventListener('click', () => {
  if (hasMoved) return;
  expandWithBounds();
});

/* Close */
closeBtn.addEventListener('click', (e) => {
  e.stopPropagation();
  sphere.classList.remove('expanded');
  window.overlay.disableMouse();
});

/* Safe expand */
function expandWithBounds() {
  const W = 380;
  const H = 280;

  const rect = sphere.getBoundingClientRect();
  let x = Math.min(rect.left, window.innerWidth - W);
  let y = Math.min(rect.top, window.innerHeight - H);

  sphere.style.left = `${Math.max(0, x)}px`;
  sphere.style.top = `${Math.max(0, y)}px`;

  sphere.classList.add('expanded');
}

/* Right-click context menu - native Windows menu */
sphere.addEventListener('contextmenu', (e) => {
  e.preventDefault();
  window.overlay.showContextMenu();
});