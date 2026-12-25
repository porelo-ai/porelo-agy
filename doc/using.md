# Using Antigravity CLI

## Sign in with your Google account

You want `agy` to work with your Google account, its default provider.

1. Run `porelo vault login agy`. To see first what it will do, run it with `--dry-run`.
2. At `Select login method: > 1. Continue with Google`, press `Enter`.
3. Open the `https://accounts.google.com/...` link it prints in a browser and approve access.
4. Google shows an authorization code. Paste it into the terminal and press `Enter`.

You sign in once: Porelo keeps the sign-in on this machine and renews it. `porelo vault list` shows it as
`google-sign-in`.

Google's terms may count this sign-in as third-party access: [in detail](details.md#googles-terms).

## Sign in with a Gemini API key

You have a Gemini API key instead.

1. Run `porelo vault put google --type api-key`.
2. Type the key. It is not shown.
3. Start tasks with `--provider google`.

## Start a task

You want `agy` to work on one of your repositories.

```
porelo project default add <address>
porelo task start <name> -p default -r <repository> --agent agy
```

- **The address** is where the repository is cloned from and where its approved work goes.
- **The name after `-r`** is shown by `porelo project default list`.

In detail: [how the sign-in is collected and renewed, and what a task reaches](details.md).
