import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthProvider';
import { identityApi } from '../api/operations';
import { Failure, Field, Notice } from '../components/ui';

export function Account() {
  const { user, login, logout } = useAuth();
  const [register, setRegister] = useState(false);
  const [error, setError] = useState<unknown>();
  const [message, setMessage] = useState('');
  const [pending, setPending] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(undefined);
    setMessage('');
    const form = new FormData(event.currentTarget);
    const email = String(form.get('email'));
    const password = String(form.get('password'));
    try {
      if (register) {
        if ([...password].length < 12 || [...password].length > 128)
          throw new Error('Use a password of 12–128 characters.');
        await identityApi.register(email, password);
        setRegister(false);
        setMessage('Your account is ready. Sign in to continue.');
      } else {
        await login(email, password);
        const from: unknown = location.state?.from;
        navigate(
          typeof from === 'string' && from.startsWith('/') && !from.startsWith('//') ? from : '/',
        );
      }
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  }
  if (user)
    return (
      <section className="account-page">
        <span className="eyebrow">YOUR ACCOUNT</span>
        <h1>Welcome back.</h1>
        <p>{user.email}</p>
        <p>Your session stays in memory. Reloading this page requires signing in again.</p>
        <div className="actions">
          <Link className="button secondary" to="/cart">
            Open shopping bag
          </Link>
          {user.roles.includes('ADMIN') && (
            <Link className="button secondary" to="/admin/products">
              Open Studio
            </Link>
          )}
          <button
            className="button"
            disabled={pending}
            onClick={async () => {
              setPending(true);
              setError(undefined);
              try {
                await logout();
              } catch (failure) {
                setError(failure);
              } finally {
                setPending(false);
              }
            }}
          >
            Sign out
          </button>
        </div>
      </section>
    );
  return (
    <section className="auth-page">
      <div className="auth-intro">
        <span className="eyebrow">A LITTLE MORE CONSIDERED</span>
        <h1>
          Your next
          <br />
          everyday begins here.
        </h1>
        <p>A clear view of your collection, your bag and your checkout.</p>
        <span className="auth-mark" aria-hidden="true">
          cc—
        </span>
      </div>
      <div className="auth-form">
        <span className="eyebrow">COMMERCECORE ACCOUNT</span>
        <h2>{register ? 'Make yourself at home.' : 'Good to see you again.'}</h2>
        <p>
          {register
            ? 'Create an account to start your collection.'
            : 'Sign in to continue shopping.'}
        </p>
        {error !== undefined && <Failure error={error} />}
        {message && <Notice>{message}</Notice>}
        <form onSubmit={submit} key={String(register)}>
          <Field label="Email">
            <input name="email" type="email" autoComplete="email" maxLength={254} required />
          </Field>
          <Field
            label="Password"
            hint={register ? '12–128 characters. Your password is never trimmed.' : undefined}
          >
            <input
              name="password"
              type="password"
              autoComplete={register ? 'new-password' : 'current-password'}
              required
            />
          </Field>
          <button className="button full" disabled={pending}>
            {pending ? 'Please wait…' : register ? 'Create account' : 'Sign in'}
          </button>
        </form>
        <button
          className="text-button"
          onClick={() => {
            setRegister(!register);
            setError(undefined);
            setMessage('');
          }}
        >
          {register ? 'Already registered? Sign in' : 'New here? Create an account'}
        </button>
        <p className="fine-print">
          Credentials stay in this tab’s memory and are cleared when you leave. No persistent
          browser token storage.
        </p>
      </div>
    </section>
  );
}
