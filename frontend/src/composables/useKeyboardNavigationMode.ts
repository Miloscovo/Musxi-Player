import { useEffect } from 'react';

export function useKeyboardNavigationMode(): void {
  useEffect(() => {
    const setMode = (active: boolean) => {
      document.documentElement.dataset.keyboardNavigation = active ? 'true' : 'false';
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Tab' && !event.ctrlKey && !event.altKey && !event.metaKey) {
        setMode(true);
      } else if (event.ctrlKey || event.altKey || event.metaKey) {
        setMode(false);
      }
    };
    const onPointerDown = () => setMode(false);
    const onBlur = () => setMode(false);

    setMode(false);
    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('pointerdown', onPointerDown, true);
    window.addEventListener('blur', onBlur);

    return () => {
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('pointerdown', onPointerDown, true);
      window.removeEventListener('blur', onBlur);
    };
  }, []);
}
