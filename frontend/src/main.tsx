import { createRoot } from 'react-dom/client';
import App from './App';
import TrayMenu from './TrayMenu';
import FullscreenAppOverlay from './FullscreenAppOverlay';
import { applyLowPowerToDocument, readLowPowerMode } from './composables/lowPowerMode';
import { isDemoMode } from './demo/context';
import './styles/tokens.css';
import './style.css';
import './shadcn.css';
import './liquid-glass.css';

if (isDemoMode()) {
  document.documentElement.dataset.demoBrowser = 'true';
}

try {
  applyLowPowerToDocument(document, readLowPowerMode(localStorage));
} catch {
  // Ignore storage errors under restricted file:// contexts.
}

const root = createRoot(document.getElementById('app')!);
const params = new URLSearchParams(location.search);
const overlay = params.get('fullscreenAppOverlay');
root.render(overlay === 'lyrics' || overlay === 'track' ? <FullscreenAppOverlay kind={overlay} /> : params.has('desktopLyrics') ? <FullscreenAppOverlay kind="lyrics" /> : params.has('tray') ? <TrayMenu /> : <App />);
window.addEventListener('pagehide', () => root.unmount(), { once: true });
