// Runs before first paint (classic script in <head>). Warden follows the system's light or dark mode unless you picked one.
try {
  if (localStorage.theme === 'light' || localStorage.theme === 'dark') document.documentElement.dataset.theme = localStorage.theme;
} catch {}
