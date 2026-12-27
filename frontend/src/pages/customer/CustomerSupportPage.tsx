import { useState, type FormEvent } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { MessageSquare, RotateCcw, Send } from 'lucide-react';
import { orderService } from '../../services/orderService';
import { supportService } from '../../services/supportService';
import { formatTime, shortId } from '../../utils/format';
import { Badge } from '../../components/Badge';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Input } from '../../components/Input';

interface ChatEntry {
  id: string;
  role: 'USER' | 'ASSISTANT';
  content: string;
  toolsUsed?: string[];
  timestamp: string;
}

export function CustomerSupportPage() {
  const [conversationId, setConversationId] = useState<string | null>(null);
  const [message, setMessage] = useState('');
  const [entries, setEntries] = useState<ChatEntry[]>([]);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'customer', 5],
    queryFn: ({ signal }) => orderService.listOrders(5, signal),
  });

  const sendMutation = useMutation({
    mutationFn: (text: string) =>
      supportService.ask({
        question: text,
        conversationId,
      }),
    onSuccess: (response, sentText) => {
      setConversationId(response.conversationId);
      setEntries((prev) => [
        ...prev,
        {
          id: `u-${Date.now()}`,
          role: 'USER',
          content: sentText,
          timestamp: response.timestamp,
        },
        {
          id: `a-${Date.now()}`,
          role: 'ASSISTANT',
          content: response.answer,
          toolsUsed: response.toolsUsed,
          timestamp: response.timestamp,
        },
      ]);
      setMessage('');
    },
  });

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = message.trim();
    if (!trimmed) {
      return;
    }
    sendMutation.mutate(trimmed);
  };

  const latestOrderId = ordersQuery.data?.[0]?.id;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">AI support</h1>
          <p className="text-sm text-fg-muted">
            Grounded answers backed strictly by authorized backend tools.
          </p>
        </div>
        {conversationId && (
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              setConversationId(null);
              setEntries([]);
              sendMutation.reset();
            }}
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            New conversation
          </Button>
        )}
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Support assistant</CardTitle>
          <CardDescription>
            {conversationId
              ? `Conversation ${shortId(conversationId)}`
              : 'Ask about order status, payment confirmation, rider assignment, or ETA.'}
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          {sendMutation.error && <ErrorBanner error={sendMutation.error} />}

          {latestOrderId && entries.length === 0 && (
            <div className="flex flex-wrap gap-2">
              {[
                `Where is my order ${latestOrderId}?`,
                `Has payment succeeded for ${latestOrderId}?`,
                `Why is order ${latestOrderId} delayed?`,
              ].map((prompt) => (
                <Button
                  key={prompt}
                  variant="outline"
                  size="sm"
                  onClick={() => setMessage(prompt)}
                >
                  {prompt.length > 42 ? `${prompt.slice(0, 42)}…` : prompt}
                </Button>
              ))}
            </div>
          )}

          <div className="min-h-[260px] space-y-3 rounded-lg border border-border bg-surface-subtle/40 p-4">
            {entries.length === 0 ? (
              <EmptyState
                icon={<MessageSquare className="h-5 w-5" aria-hidden="true" />}
                title="No messages yet"
                description="Send a question below. When LLM_ENABLED is false on the backend, a safe 503 banner is displayed."
              />
            ) : (
              entries.map((entry) => (
                <div
                  key={entry.id}
                  className={
                    entry.role === 'USER'
                      ? 'ml-auto max-w-[85%] rounded-lg border border-accent bg-accent px-4 py-3 text-sm text-accent-fg'
                      : 'mr-auto max-w-[85%] rounded-lg border border-border bg-surface px-4 py-3 text-sm text-fg'
                  }
                >
                  {/* Strictly plain text — never dangerouslySetInnerHTML. */}
                  <p className="whitespace-pre-wrap break-words">{entry.content}</p>
                  <div className="mt-2 flex flex-wrap items-center gap-1.5 text-[11px] opacity-75">
                    <span>{formatTime(entry.timestamp)}</span>
                    {entry.toolsUsed?.map((tool) => (
                      <Badge key={tool} variant="outline">
                        {tool}
                      </Badge>
                    ))}
                  </div>
                </div>
              ))
            )}
          </div>

          <form onSubmit={handleSubmit} className="flex flex-col gap-2 sm:flex-row sm:items-end">
            <div className="flex-1">
              <Input
                label="Message"
                maxLength={1000}
                placeholder="Ask about your order status or ETA..."
                value={message}
                onChange={(e) => setMessage(e.target.value)}
              />
            </div>
            <Button type="submit" isLoading={sendMutation.isPending}>
              <Send className="h-4 w-4" aria-hidden="true" />
              Send
            </Button>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
