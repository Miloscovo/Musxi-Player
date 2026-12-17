import * as React from 'react';
import * as PopoverPrimitive from '@radix-ui/react-popover';
import { cn } from '@/lib/utils';

type AppRegionStyle = React.CSSProperties & { WebkitAppRegion?: 'drag' | 'no-drag' };

export interface SelectOption {
  value: string;
  label: string;
  disabled?: boolean;
}

export interface SelectProps {
  value?: string;
  defaultValue?: string;
  options: readonly SelectOption[];
  onValueChange?: (value: string) => void;
  placeholder?: string;
  disabled?: boolean;
  id?: string;
  className?: string;
  contentClassName?: string;
  'aria-label'?: string;
  'aria-labelledby'?: string;
  'aria-describedby'?: string;
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
}

function findNextEnabledIndex(
  options: readonly SelectOption[],
  startIndex: number,
  step: 1 | -1,
): number {
  const len = options.length;
  if (len === 0) return -1;
  if (startIndex < 0 || startIndex >= len) {
    return findBoundaryEnabledIndex(options, step === 1);
  }
  for (let offset = 1; offset <= len; offset += 1) {
    const idx = (startIndex + step * offset + len) % len;
    if (!options[idx]?.disabled) return idx;
  }
  return -1;
}

function findBoundaryEnabledIndex(
  options: readonly SelectOption[],
  fromStart: boolean,
): number {
  if (fromStart) return options.findIndex((option) => !option.disabled);
  for (let idx = options.length - 1; idx >= 0; idx -= 1) {
    if (!options[idx]?.disabled) return idx;
  }
  return -1;
}

const Select = React.forwardRef<HTMLButtonElement, SelectProps>(function Select(
  {
    value: controlledValue,
    defaultValue,
    options,
    onValueChange,
    placeholder = '请选择',
    disabled = false,
    id,
    className,
    contentClassName,
    'aria-label': ariaLabel,
    'aria-labelledby': ariaLabelledBy,
    'aria-describedby': ariaDescribedBy,
    open: controlledOpen,
    onOpenChange,
  },
  ref,
) {
  const listboxId = React.useId();
  const triggerRef = React.useRef<HTMLButtonElement | null>(null);
  const optionRefs = React.useRef<(HTMLButtonElement | null)[]>([]);
  const openFocusIntentRef = React.useRef<'selected' | 'first' | 'last'>('selected');

  const [uncontrolledValue, setUncontrolledValue] = React.useState<string | undefined>(defaultValue);
  const [uncontrolledOpen, setUncontrolledOpen] = React.useState(false);

  const isValueControlled = controlledValue !== undefined;
  const currentValue = isValueControlled ? controlledValue : uncontrolledValue;
  const isOpenControlled = controlledOpen !== undefined;
  const isOpen = disabled ? false : isOpenControlled ? controlledOpen : uncontrolledOpen;

  const selectedIndex = options.findIndex((option) => option.value === currentValue);
  const selectedOption = selectedIndex >= 0 ? options[selectedIndex] : undefined;

  const [activeIndex, setActiveIndex] = React.useState<number>(() =>
    selectedIndex >= 0 && !options[selectedIndex]?.disabled
      ? selectedIndex
      : findBoundaryEnabledIndex(options, true),
  );

  const setOpen = React.useCallback(
    (nextOpen: boolean) => {
      if (disabled && nextOpen) return;
      if (!isOpenControlled) setUncontrolledOpen(nextOpen);
      onOpenChange?.(nextOpen);
    },
    [disabled, isOpenControlled, onOpenChange],
  );

  const setRefs = React.useCallback(
    (node: HTMLButtonElement | null) => {
      triggerRef.current = node;
      if (typeof ref === 'function') ref(node);
      else if (ref) ref.current = node;
    },
    [ref],
  );

  const focusOption = React.useCallback((index: number) => {
    if (index < 0) return;
    setActiveIndex(index);
    optionRefs.current[index]?.focus();
  }, []);

  const commitSelection = React.useCallback(
    (option: SelectOption) => {
      if (option.disabled || disabled) return;
      if (!isValueControlled) setUncontrolledValue(option.value);
      if (option.value !== currentValue) onValueChange?.(option.value);
      setOpen(false);
      triggerRef.current?.focus();
    },
    [disabled, isValueControlled, currentValue, onValueChange, setOpen],
  );

  const handleTriggerKeyDown: React.KeyboardEventHandler<HTMLButtonElement> = (event) => {
    if (disabled) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (!isOpen) {
        const intent = event.key === 'ArrowUp' ? 'last' : 'first';
        openFocusIntentRef.current = intent;
        const initial =
          selectedIndex >= 0 && !options[selectedIndex]?.disabled
            ? selectedIndex
            : findBoundaryEnabledIndex(options, intent !== 'last');
        setActiveIndex(initial);
        setOpen(true);
      }
    }
  };

  const handleListboxKeyDown: React.KeyboardEventHandler<HTMLDivElement> = (event) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      setOpen(false);
      triggerRef.current?.focus();
      return;
    }
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      const next = findNextEnabledIndex(options, activeIndex, 1);
      focusOption(next);
      return;
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault();
      const prev = findNextEnabledIndex(options, activeIndex, -1);
      focusOption(prev);
      return;
    }
    if (event.key === 'Home') {
      event.preventDefault();
      focusOption(findBoundaryEnabledIndex(options, true));
      return;
    }
    if (event.key === 'End') {
      event.preventDefault();
      focusOption(findBoundaryEnabledIndex(options, false));
      return;
    }
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      const target = options[activeIndex];
      if (target && !target.disabled) commitSelection(target);
    }
  };

  const handleContentOpenAutoFocus = (event: Event) => {
    const intent = openFocusIntentRef.current;
    openFocusIntentRef.current = 'selected';
    const initial =
      selectedIndex >= 0 && !options[selectedIndex]?.disabled
        ? selectedIndex
        : findBoundaryEnabledIndex(options, intent !== 'last');
    if (initial >= 0) {
      event.preventDefault();
      setActiveIndex(initial);
      optionRefs.current[initial]?.focus();
    }
  };

  const contentStyle: AppRegionStyle = { WebkitAppRegion: 'no-drag' };

  return (
    <PopoverPrimitive.Root open={isOpen} onOpenChange={setOpen}>
      <PopoverPrimitive.Trigger asChild>
        <button
          ref={setRefs}
          id={id}
          type="button"
          role="combobox"
          aria-expanded={isOpen}
          aria-haspopup="listbox"
          aria-controls={isOpen ? listboxId : undefined}
          aria-label={ariaLabel}
          aria-labelledby={ariaLabelledBy}
          aria-describedby={ariaDescribedBy}
          data-slot="select-trigger"
          data-state={isOpen ? 'open' : 'closed'}
          disabled={disabled}
          onKeyDown={handleTriggerKeyDown}
          className={cn(
            'tw:inline-flex tw:h-9 tw:min-w-[140px] tw:items-center tw:justify-between tw:gap-2 tw:rounded-[var(--radius-sm)] tw:border tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:px-3 tw:text-sm tw:text-[var(--ink-primary)] tw:cursor-pointer tw:[font-family:inherit] tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)] tw:outline-none tw:hover:bg-[var(--hover-surface)] tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
            className,
          )}
        >
          <span
            data-slot="select-value"
            className={cn(
              'tw:truncate',
              !selectedOption && 'tw:text-[var(--ink-muted)]',
            )}
          >
            {selectedOption ? selectedOption.label : placeholder}
          </span>
          <svg
            viewBox="0 0 16 16"
            fill="none"
            aria-hidden="true"
            className={cn(
              'tw:size-4 tw:shrink-0 tw:text-[var(--ink-muted)] tw:transition-transform tw:duration-[var(--dur-fast,120ms)]',
              isOpen && 'tw:rotate-180',
            )}
          >
            <path
              d="M4 6l4 4 4-4"
              stroke="currentColor"
              strokeWidth="1.5"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
        </button>
      </PopoverPrimitive.Trigger>
      <PopoverPrimitive.Portal>
        <PopoverPrimitive.Content
          data-slot="select-content"
          align="start"
          sideOffset={4}
          collisionPadding={12}
          onOpenAutoFocus={handleContentOpenAutoFocus}
          style={contentStyle}
          className={cn(
            'tw:z-[var(--z-popover)] tw:[-webkit-app-region:no-drag] tw:min-w-[var(--radix-popover-trigger-width)] tw:max-h-[260px] tw:overflow-y-auto tw:rounded-[var(--radius-md)] tw:border tw:border-[var(--border-modal,var(--border-subtle))] tw:bg-[var(--surface-modal)] tw:p-1 tw:text-[var(--ink-primary)] tw:shadow-[var(--shadow-md)] tw:outline-none',
            contentClassName,
          )}
        >
          <div
            id={listboxId}
            role="listbox"
            data-slot="select-listbox"
            aria-label={ariaLabel}
            aria-labelledby={ariaLabelledBy}
            onKeyDown={handleListboxKeyDown}
            className="tw:flex tw:flex-col tw:gap-0.5"
          >
            {options.map((option, index) => {
              const isSelected = option.value === currentValue;
              return (
                <button
                  key={option.value}
                  ref={(node) => {
                    optionRefs.current[index] = node;
                  }}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  aria-disabled={option.disabled || undefined}
                  disabled={option.disabled}
                  data-slot="select-option"
                  data-state={isSelected ? 'checked' : 'unchecked'}
                  tabIndex={activeIndex === index ? 0 : -1}
                  onMouseEnter={() => {
                    if (!option.disabled) setActiveIndex(index);
                  }}
                  onClick={() => commitSelection(option)}
                  className={cn(
                    'tw:flex tw:w-full tw:items-center tw:justify-between tw:gap-2 tw:rounded-[var(--radius-sm)] tw:border-0 tw:bg-transparent tw:px-2.5 tw:py-1.5 tw:text-left tw:text-sm tw:[font-family:inherit] tw:cursor-pointer tw:outline-none tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:enabled:hover:bg-[var(--hover-surface)] tw:focus-visible:bg-[var(--hover-surface)] tw:focus-visible:ring-2 tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
                    isSelected
                      ? 'tw:bg-[var(--appearance-selected,var(--accent-soft))] tw:font-medium tw:text-[var(--appearance-ink,var(--accent-text))]'
                      : 'tw:text-[var(--ink-primary)]',
                  )}
                >
                  <span className="tw:truncate">{option.label}</span>
                  {isSelected && (
                    <svg
                      viewBox="0 0 16 16"
                      fill="none"
                      aria-hidden="true"
                      className="tw:size-3.5 tw:shrink-0"
                    >
                      <path
                        d="M3.5 8.5 6.5 11.5 12.5 4.5"
                        stroke="currentColor"
                        strokeWidth="1.75"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      />
                    </svg>
                  )}
                </button>
              );
            })}
          </div>
        </PopoverPrimitive.Content>
      </PopoverPrimitive.Portal>
    </PopoverPrimitive.Root>
  );
});

export { Select };
