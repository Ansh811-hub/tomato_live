import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/authContext';
import { ApiError } from '../api/client';
import { homePathForRole } from '../utils/roles';
import { Button } from '../components/Button';
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '../components/Card';
import { Input } from '../components/Input';
import { ThemeToggle } from '../components/ThemeToggle';

export function LoginPage() {
  const { login } = useAuth();
  const navigate = useNavigate();

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setFormError(null);
    setFieldErrors({});
    setSubmitting(true);

    try {
      const profile = await login({ email: email.trim(), password });
      navigate(homePathForRole(profile.role), { replace: true });
    } catch (error) {
      if (error instanceof ApiError) {
        setFieldErrors(error.fieldErrors);
        setFormError(error.message);
      } else {
        setFormError('Unable to sign in. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex min-h-screen flex-col bg-bg text-fg">
      <header className="flex h-14 items-center justify-between border-b border-border px-6">
        <span className="text-sm font-semibold tracking-tight">Tomato Live</span>
        <ThemeToggle />
      </header>

      <main className="flex flex-1 items-center justify-center p-6">
        <Card className="w-full max-w-sm">
          <CardHeader>
            <CardTitle>Sign in</CardTitle>
            <CardDescription>Access your Tomato Live workspace.</CardDescription>
          </CardHeader>
          <form onSubmit={handleSubmit} noValidate>
            <CardContent className="space-y-4">
              {formError && (
                <div
                  role="alert"
                  className="rounded-md border border-border-strong bg-surface-subtle px-3 py-2.5 text-xs font-medium text-fg"
                >
                  {formError}
                </div>
              )}

              <Input
                label="Email"
                type="email"
                name="email"
                autoComplete="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                error={fieldErrors.email}
                placeholder="you@example.com"
              />

              <Input
                label="Password"
                type="password"
                name="password"
                autoComplete="current-password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                error={fieldErrors.password}
                placeholder="Enter your password"
              />

              <Button type="submit" className="w-full" isLoading={submitting}>
                Sign in
              </Button>
            </CardContent>
          </form>
          <CardFooter className="justify-center text-xs text-fg-muted">
            <span>
              New customer?{' '}
              <Link to="/register" className="font-medium text-fg underline underline-offset-4">
                Create an account
              </Link>
            </span>
          </CardFooter>
        </Card>
      </main>
    </div>
  );
}
