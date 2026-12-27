import { useId, type InputHTMLAttributes } from 'react';
import { cn } from '../utils/cn';

interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  helperText?: string;
  error?: string;
}

export function Input({
  label,
  helperText,
  error,
  id,
  className,
  ...props
}: InputProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const descriptionId = `${inputId}-desc`;

  return (
    <div className="space-y-1.5">
      {label && (
        <label htmlFor={inputId} className="block text-sm font-medium text-fg">
          {label}
        </label>
      )}
      <input
        id={inputId}
        aria-invalid={Boolean(error)}
        aria-describedby={error || helperText ? descriptionId : undefined}
        className={cn(
          'block h-10 w-full rounded-md border bg-surface px-3 text-sm text-fg placeholder:text-fg-muted',
          'transition-colors duration-150',
          'disabled:cursor-not-allowed disabled:bg-surface-subtle disabled:opacity-60',
          error ? 'border-border-strong' : 'border-border hover:border-fg-muted',
          className,
        )}
        {...props}
      />
      {error ? (
        <p id={descriptionId} role="alert" className="text-xs font-medium text-fg">
          {error}
        </p>
      ) : helperText ? (
        <p id={descriptionId} className="text-xs text-fg-muted">
          {helperText}
        </p>
      ) : null}
    </div>
  );
}
