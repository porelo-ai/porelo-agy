# Antigravity CLI adapter

Runs [Antigravity CLI](https://github.com/google-antigravity/antigravity-cli) (`agy`) inside
[Porelo](https://github.com/porelo-ai/porelo).

- **A hardened container per task**, reaching only what it needs.
- **Your credential stays on the machine**; the task never holds it.
- **Its work waits for your review.**
- **Google's terms are a risk for the sign-in:** they call using Antigravity's sign-in through third-party
  software a breach that may suspend the account. The requests are `agy`'s own and the broker only keeps the
  token out of the container; whether Google reads that as third-party access is not known. The API-key path
  is not touched by it.

Sign in once with your Google account, then give `agy` a repository to work on:

```
porelo vault login agy
porelo project default add <address>
porelo task start <name> -p default -r <repository> --agent agy
```

The login prints a Google link; open it in a browser, approve access and paste the code Google shows
back into the terminal. With a Gemini API key instead, start the task with `--provider google`.

## Install

Set Porelo's package repository up once, as Porelo's
[getting started](https://github.com/porelo-ai/porelo/blob/main/doc/getting-started.md) describes,
then:

```
sudo apt install porelo-agent-agy      # or: sudo dnf install porelo-agent-agy
```

It needs Porelo 0.5.1~snapshot.318 or newer. `porelo agents` lists it at once; nothing has to be
registered.

## How it works

- **The package is the adapter only:** a task image downloads the pinned Antigravity CLI archive and
  verifies its digest before extraction.
- **The task never holds your credential:** it gets only a phantom token, and Porelo keeps the Google
  sign-in or API key on the machine and renews the sign-in there.
- **The task reaches only what `agy` needs:** its user-info request, `antigravity-unleash.goog`,
  `play.googleapis.com` and its self-updater are refused.

- Using it: [sign in, start a task and more](using.md).
- In detail: [how it works inside](details.md).
- Why it works the way it does: [the decisions](https://github.com/porelo-ai/porelo-agy/blob/main/doc/decisions.md).
