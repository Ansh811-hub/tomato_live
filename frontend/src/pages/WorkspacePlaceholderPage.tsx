import { Layers } from 'lucide-react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/Card';
import { EmptyState } from '../components/EmptyState';

interface WorkspacePlaceholderPageProps {
  title: string;
  description: string;
}

export function WorkspacePlaceholderPage({ title, description }: WorkspacePlaceholderPageProps) {
  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">{title}</h1>
        <p className="text-sm text-fg-muted">{description}</p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Foundation ready</CardTitle>
          <CardDescription>
            Authentication, role guards, API client, and SSE streaming client are configured.
          </CardDescription>
        </CardHeader>
        <CardContent>
          <EmptyState
            icon={<Layers className="h-5 w-5" aria-hidden="true" />}
            title="Feature views scheduled for next milestone"
            description="This workspace shell preserves the shared monochrome design system and awaits domain feature modules."
          />
        </CardContent>
      </Card>
    </div>
  );
}
