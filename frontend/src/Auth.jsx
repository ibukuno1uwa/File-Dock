import React, { useState } from 'react';
import { request } from './api.js';
import { Logo } from './icons.jsx';
import { Scene } from './previews.jsx';

export function Auth({ onSignedIn }) {
  const [creating, setCreating] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');

  async function signIn(email, password) {
    if (creating) {
      const response = await request('/auth/signup', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password }),
      });
      if (response.status === 409) return 'An account with this email already exists.';
      if (response.status === 429) return 'Too many new accounts from this network. Try again tomorrow.';
      if (response.status === 400) return 'Enter a valid email and a password of 8 to 72 characters.';
      if (!response.ok) return `Could not create the account (HTTP ${response.status}).`;
    }
    const response = await request('/auth/login', { method: 'POST', body: new URLSearchParams({ email, password }) });
    if (response.status === 429) return 'Too many tries. Wait 15 minutes, then try again.';
    if (response.status === 401) return 'Wrong email or password.';
    if (!response.ok) return `Could not log in (HTTP ${response.status}).`;
    await onSignedIn();
    return '';
  }

  async function submit(event) {
    event.preventDefault();
    if (busy) return;
    const { email, password } = Object.fromEntries(new FormData(event.currentTarget));
    setBusy(true);
    setMessage('');
    try {
      setMessage(await signIn(email, password));
    } catch {
      setMessage('Could not reach the server.');
    }
    setBusy(false);
  }

  return (
    <main className="login">
      <form onSubmit={submit}>
        <Logo />
        <h1>{creating ? 'Create your account' : 'Welcome back'}</h1>
        <p>{creating ? 'Use a password of at least 8 characters.' : 'Log in to get to your files.'}</p>
        <label>
          Email
          <input name="email" type="email" autoComplete="username" maxLength="254" required />
        </label>
        <label>
          Password
          <input
            name="password"
            type="password"
            autoComplete={creating ? 'new-password' : 'current-password'}
            minLength={creating ? 8 : undefined}
            maxLength="72"
            required
          />
        </label>
        <button className="big" disabled={busy} type="submit">
          {busy ? 'Please wait…' : creating ? 'Create account' : 'Log in'}
        </button>
        <div className="message" role="status">{message}</div>
        <button
          type="button"
          className="sw"
          disabled={busy}
          onClick={() => {
            setCreating(!creating);
            setMessage('');
          }}
        >
          {creating ? 'Log in instead' : 'Create an account'}
        </button>
      </form>
      <Scene />
    </main>
  );
}
