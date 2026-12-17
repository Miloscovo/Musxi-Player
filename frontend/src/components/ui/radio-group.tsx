import * as React from 'react';
import { cn } from '@/lib/utils';

interface RadioGroupContextValue {
  value: string | undefined;
  disabled: boolean;
  onSelect: (nextValue: string) => void;
}

const RadioGroupContext = React.createContext<RadioGroupContextValue | null>(null);

export interface RadioGroupProps extends React.ComponentPropsWithoutRef<'div'> {
  value?: string;
  defaultValue?: string;
  onValueChange?: (value: string) => void;
  disabled?: boolean;
  orientation?: 'horizontal' | 'vertical';
}

const RadioGroup = React.forwardRef<HTMLDivElement, RadioGroupProps>(function RadioGroup(
  {
    value: controlledValue,
    defaultValue,
    onValueChange,
    disabled = false,
    orientation = 'horizontal',
    className,
    onKeyDown,
    children,
    ...props
  },
  ref,
) {
  const [uncontrolledValue, setUncontrolledValue] = React.useState<string | undefined>(defaultValue);
  const isControlled = controlledValue !== undefined;
  const currentValue = isControlled ? controlledValue : uncontrolledValue;

  const handleSelect = React.useCallback(
    (nextValue: string) => {
      if (disabled) return;
      if (!isControlled) setUncontrolledValue(nextValue);
      if (nextValue !== currentValue) onValueChange?.(nextValue);
    },
    [disabled, isControlled, currentValue, onValueChange],
  );

  const handleKeyDown: React.KeyboardEventHandler<HTMLDivElement> = (event) => {
    onKeyDown?.(event);
    if (event.defaultPrevented || disabled) return;

    const isNext = event.key === 'ArrowRight' || event.key === 'ArrowDown';
    const isPrev = event.key === 'ArrowLeft' || event.key === 'ArrowUp';
    const isHome = event.key === 'Home';
    const isEnd = event.key === 'End';
    if (!isNext && !isPrev && !isHome && !isEnd) return;

    const items = Array.from(
      event.currentTarget.querySelectorAll<HTMLButtonElement>('[role="radio"]:not([disabled])'),
    );
    if (items.length === 0) return;

    event.preventDefault();
    const activeIndex = items.findIndex((item) => item === document.activeElement);
    const selectedIndex = items.findIndex((item) => item.getAttribute('aria-checked') === 'true');
    const baseIndex = activeIndex >= 0 ? activeIndex : selectedIndex >= 0 ? selectedIndex : 0;

    let targetIndex = baseIndex;
    if (isHome) targetIndex = 0;
    else if (isEnd) targetIndex = items.length - 1;
    else if (isNext) targetIndex = (baseIndex + 1) % items.length;
    else if (isPrev) targetIndex = (baseIndex - 1 + items.length) % items.length;

    const target = items[targetIndex];
    if (!target) return;
    target.focus();
    const nextVal = target.dataset.value;
    if (nextVal !== undefined) handleSelect(nextVal);
  };

  const contextValue = React.useMemo<RadioGroupContextValue>(
    () => ({ value: currentValue, disabled, onSelect: handleSelect }),
    [currentValue, disabled, handleSelect],
  );

  return (
    <RadioGroupContext.Provider value={contextValue}>
      <div
        ref={ref}
        role="radiogroup"
        aria-orientation={orientation}
        data-slot="radio-group"
        data-orientation={orientation}
        onKeyDown={handleKeyDown}
        className={cn(
          'tw:flex tw:gap-2',
          orientation === 'vertical' ? 'tw:flex-col' : 'tw:flex-row tw:flex-wrap tw:items-center',
          className,
        )}
        {...props}
      >
        {children}
      </div>
    </RadioGroupContext.Provider>
  );
});

export interface RadioGroupItemProps
  extends Omit<React.ComponentPropsWithoutRef<'button'>, 'role' | 'type' | 'aria-checked'> {
  value: string;
  unstyled?: boolean;
}

const RadioGroupItem = React.forwardRef<HTMLButtonElement, RadioGroupItemProps>(
  function RadioGroupItem(
    { value, disabled: itemDisabled, unstyled = false, className, onClick, tabIndex, children, ...props },
    ref,
  ) {
    const group = React.useContext(RadioGroupContext);
    const selected = group ? group.value === value : false;
    const isDisabled = Boolean(group?.disabled || itemDisabled);
    const computedTabIndex =
      tabIndex !== undefined ? tabIndex : selected || group?.value === undefined ? 0 : -1;

    const handleClick: React.MouseEventHandler<HTMLButtonElement> = (event) => {
      onClick?.(event);
      if (isDisabled || event.defaultPrevented) return;
      group?.onSelect(value);
    };

    return (
      <button
        ref={ref}
        type="button"
        role="radio"
        aria-checked={selected}
        data-slot="radio-group-item"
        data-state={selected ? 'checked' : 'unchecked'}
        data-value={value}
        disabled={isDisabled}
        tabIndex={computedTabIndex}
        onClick={handleClick}
        className={
          unstyled
            ? cn(className)
            : cn(
                'tw:inline-flex tw:items-center tw:justify-center tw:gap-1.5 tw:rounded-[var(--radius-sm)] tw:border tw:px-3 tw:py-1.5 tw:text-sm tw:font-medium tw:cursor-pointer tw:[font-family:inherit] tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)] tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
                selected
                  ? 'tw:border-[var(--accent-fill)] tw:bg-[var(--appearance-selected,var(--accent-soft))] tw:text-[var(--appearance-ink,var(--accent-text))]'
                  : 'tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:text-[var(--ink-primary)] tw:hover:bg-[var(--hover-surface)]',
                className,
              )
        }
        {...props}
      >
        {children}
      </button>
    );
  },
);

export { RadioGroup, RadioGroupItem };
