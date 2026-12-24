import React, { useCallback, useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { request } from './api.js';
import { Auth } from './Auth.jsx';
import { Drive } from './Drive.jsx';
import './styles.css';

function App() {
  // undefined while checking, null when signed out.
  const [user, setUser] = useState(undefined);
  const [error, setError] = useState('');

  const loadUser = useCallback(async () => {
    try {
      const response = await request('/auth/me');
      if (response.ok) setUser(await response.json());
      setError(response.ok || response.status === 401 ? '' : `Could not load your account (HTTP ${response.status}).`);
    } catch {
      setError('Could not reach the server.');
    }
  }, []);

  useEffect(() => {
    const signedOut = () => setUser(null);
    window.addEventListener('signed-out', signedOut);
    loadUser();
    return () => window.removeEventListener('signed-out', signedOut);
  }, [loadUser]);

  async function logOut() {
    try {
      const response = await request('/auth/logout', { method: 'POST' });
      if (!response.ok) {
        setError(`Could not log out (HTTP ${response.status}).`);
        return;
      }
    } catch {
      setError('Could not reach the server.');
      return;
    }
    // Shows the login form and fetches the fresh token that logging in needs.
    await loadUser();
  }

  if (error) {
    return (
      <main className="notice" role="alert">
        {error}
        <button type="button" className="big" style={{ padding: '0 18px' }} onClick={loadUser}>Try again</button>
      </main>
    );
  }
  if (user === undefined) return null;
  return user ? <Drive user={user} onLogOut={logOut} /> : <Auth onSignedIn={loadUser} />;
}

createRoot(document.getElementById('root')).render(<App />);
