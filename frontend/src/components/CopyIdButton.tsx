import { Check, Copy } from 'lucide-react';
import { useState } from 'react';
import { shortId } from '../utils/format';

interface CopyIdButtonProps {
  value: string;
  compact?: boolean;
}

export function CopyIdButton({ value, compact = true }: CopyIdButtonProps) {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard unavailable in restricted contexts.
    }
  };

  return (
    <button
      type="button"
      onClick={handleCopy}
      title={value}
      aria-label={`Copy ID ${value}`}
      className="inline-flex items-center gap-1 rounded-sm border border-transparent px-1 py-0.5 font-mono text-xs text-fg-muted transition-colors hover:border-border hover:bg-surface-subtle hover:text-fg"
    >
      <span>{compact ? shortId(value) : value}</span>
      {copied ? (
        <Check className="h-3 w-3 text-fg" aria-hidden="true" />
      ) : (
        <Copy className="h-3 w-3" aria-hidden="true" />
      )}
    </button>
  );
}
