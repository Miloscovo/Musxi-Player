import * as React from 'react';
import { cn } from '@/lib/utils';
import { Button } from './button';

interface TabsContextValue {
  value: string;
  onValueChange: (value: string) => void;
  baseId: string;
}

const TabsContext = React.createContext<TabsContextValue | null>(null);

function useTabsContext(component: string): TabsContextValue {
  const ctx = React.useContext(TabsContext);
  if (!ctx) {
    throw new Error(`${component} must be used within <Tabs>`);
  }
  return ctx;
}

function getTabElementId(baseId: string, value: string): string {
  return `${baseId}-tab-${encodeURIComponent(value)}`;
}

function getPanelElementId(baseId: string, value: string): string {
  return `${baseId}-panel-${encodeURIComponent(value)}`;
}

export interface TabsProps extends React.ComponentPropsWithoutRef<'div'> {
  value?: string;
  defaultValue?: string;
  onValueChange?: (value: string) => void;
}

const Tabs = React.forwardRef<HTMLDivElement, TabsProps>(function Tabs(
  { value: controlledValue, defaultValue = '', onValueChange, className, ...props },
  ref,
) {
  const [uncontrolledValue, setUncontrolledValue] = React.useState(defaultValue);
  const baseId = React.useId();
  const isControlled = controlledValue !== undefined;
  const value = isControlled ? controlledValue : uncontrolledValue;

  const handleValueChange = React.useCallback(
    (next: string) => {
      if (!isControlled) {
        setUncontrolledValue(next);
      }
      onValueChange?.(next);
    },
    [isControlled, onValueChange],
  );

  const ctx = React.useMemo<TabsContextValue>(
    () => ({ value, onValueChange: handleValueChange, baseId }),
    [value, handleValueChange, baseId],
  );

  return (
    <TabsContext.Provider value={ctx}>
      <div
        ref={ref}
        data-slot="tabs"
        className={cn('tw:flex tw:flex-col tw:gap-3', className)}
        {...props}
      />
    </TabsContext.Provider>
  );
});

export interface TabsListProps extends React.ComponentPropsWithoutRef<'div'> {}

const TabsList = React.forwardRef<HTMLDivElement, TabsListProps>(function TabsList(
  { className, onKeyDown, ...props },
  ref,
) {
  const localRef = React.useRef<HTMLDivElement | null>(null);
  const setRef = React.useCallback(
    (node: HTMLDivElement | null) => {
      localRef.current = node;
      if (typeof ref === 'function') ref(node);
      else if (ref) ref.current = node;
    },
    [ref],
  );

  React.useEffect(() => {
    const root = localRef.current;
    if (!root) return;
    const enabledTabs = Array.from(
      root.querySelectorAll<HTMLButtonElement>('[role="tab"]:not(:disabled)'),
    );
    if (!enabledTabs.length) return;
    const hasSelectedEnabled = enabledTabs.some(
      (tab) => tab.getAttribute('aria-selected') === 'true',
    );
    enabledTabs.forEach((tab, index) => {
      tab.tabIndex = (
        hasSelectedEnabled ? tab.getAttribute('aria-selected') === 'true' : index === 0
      )
        ? 0
        : -1;
    });
  });

  const handleKeyDown: React.KeyboardEventHandler<HTMLDivElement> = (event) => {
    onKeyDown?.(event);
    if (event.defaultPrevented) return;
    if (
      event.key !== 'ArrowRight' &&
      event.key !== 'ArrowLeft' &&
      event.key !== 'Home' &&
      event.key !== 'End'
    ) {
      return;
    }
    const tabs = Array.from(
      event.currentTarget.querySelectorAll<HTMLButtonElement>('[role="tab"]:not(:disabled)'),
    );
    if (!tabs.length) return;
    const activeTab = (document.activeElement as HTMLElement | null)?.closest(
      '[role="tab"]',
    ) as HTMLButtonElement | null;
    const currentIndex = activeTab ? tabs.indexOf(activeTab) : -1;
    let nextIndex = currentIndex;
    if (event.key === 'ArrowRight') {
      nextIndex = currentIndex === -1 ? 0 : (currentIndex + 1) % tabs.length;
    } else if (event.key === 'ArrowLeft') {
      nextIndex =
        currentIndex === -1
          ? tabs.length - 1
          : (currentIndex - 1 + tabs.length) % tabs.length;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = tabs.length - 1;
    }
    event.preventDefault();
    const target = tabs[nextIndex];
    target?.focus();
    target?.click();
  };

  return (
    <div
      ref={setRef}
      role="tablist"
      data-slot="tabs-list"
      onKeyDown={handleKeyDown}
      className={cn(
        'tw:inline-flex tw:items-center tw:gap-1 tw:rounded-[var(--radius-md)] tw:bg-[var(--surface-input)] tw:p-1',
        className,
      )}
      {...props}
    />
  );
});

export interface TabsTriggerProps
  extends Omit<React.ComponentPropsWithoutRef<'button'>, 'role' | 'aria-selected' | 'id' | 'type'> {
  value: string;
}

const TabsTrigger = React.forwardRef<HTMLButtonElement, TabsTriggerProps>(function TabsTrigger(
  { value, className, disabled, onClick, ...props },
  ref,
) {
  const ctx = useTabsContext('TabsTrigger');
  const selected = ctx.value === value;
  const tabId = getTabElementId(ctx.baseId, value);
  const panelId = getPanelElementId(ctx.baseId, value);

  const handleClick: React.MouseEventHandler<HTMLButtonElement> = (event) => {
    onClick?.(event);
    if (disabled || selected || event.defaultPrevented) return;
    ctx.onValueChange(value);
  };

  return (
    <Button
      ref={ref}
      variant="unstyled"
      {...props}
      id={tabId}
      type="button"
      role="tab"
      aria-selected={selected}
      aria-controls={selected ? panelId : undefined}
      tabIndex={selected ? 0 : -1}
      data-tabs-trigger=""
      data-state={selected ? 'active' : 'inactive'}
      disabled={disabled}
      onClick={handleClick}
      className={cn(
        'tw:inline-flex tw:items-center tw:justify-center tw:gap-2 tw:rounded-[calc(var(--radius-md)-2px)] tw:border-0 tw:px-3 tw:py-1.5 tw:text-sm tw:font-medium tw:cursor-pointer tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)] tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
        selected
          ? 'tw:bg-[var(--surface-elevated)] tw:text-[var(--ink-primary)] tw:shadow-xs'
          : 'tw:bg-transparent tw:text-[var(--ink-muted)] tw:hover:text-[var(--ink-primary)]',
        className,
      )}
    />
  );
});

export interface TabsContentProps
  extends Omit<React.ComponentPropsWithoutRef<'div'>, 'id'> {
  value: string;
}

const TabsContent = React.forwardRef<HTMLDivElement, TabsContentProps>(function TabsContent(
  { value, className, ...props },
  ref,
) {
  const ctx = useTabsContext('TabsContent');
  const selected = ctx.value === value;
  const tabId = getTabElementId(ctx.baseId, value);
  const panelId = getPanelElementId(ctx.baseId, value);

  if (!selected) return null;

  return (
    <div
      ref={ref}
      id={panelId}
      role="tabpanel"
      aria-labelledby={tabId}
      tabIndex={0}
      data-slot="tabs-content"
      data-state="active"
      className={cn('tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50', className)}
      {...props}
    />
  );
});

export { Tabs, TabsList, TabsTrigger, TabsContent };
