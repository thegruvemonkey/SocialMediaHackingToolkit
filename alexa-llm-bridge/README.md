# Alexa skill → your own LLM (Claude, Grok, Gemini)

This runs a custom Alexa skill whose backend calls the Claude, Grok or Gemini API. It needs **no changes to the Echo**. Amazon keeps the wake word and speech-to-text. You keep the answers.

```
"Alexa, ask my assistant <question>" → Alexa skill → HTTPS tunnel → app.py → Claude / Grok / Gemini API
```

Limits to know up front:
- Alexa only sends text to a skill endpoint. The skill can't see or control the device's firmware, and it can't tell who is speaking.
- Alexa gives a skill a few seconds to answer. Answers are capped and kept short, and a slow provider falls through to the next one.
- You pay per API call. Keys are read from environment variables and never written to the code.

## 1. Create the skill (Alexa Developer Console)

1. Go to https://developer.amazon.com/alexa/console/ask and create a **Custom** skill, **Provision your own** backend, with the name "My Assistant".
2. Under **Interaction Model → JSON Editor**, paste `interaction_model.json` and click **Build Model**.
3. Under **Endpoint**, choose **HTTPS**. Set the URL to `https://<your-tunnel-host>/alexa` (step 3 below), and choose "My development endpoint is a sub-domain of a domain that has a wildcard certificate" only if that applies. Otherwise leave the default certificate option.
4. Copy the **Skill ID** (looks like `amzn1.ask.skill.…`).
5. Testing is set to **Development**. Development skills work on every Echo signed in to your own Amazon account, with no certification step.

## 2. Configure and run the server

```bash
cd alexa-llm-bridge
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt

export ALEXA_SKILL_ID="amzn1.ask.skill.xxxxxxxx"   # from step 1.4
export ANTHROPIC_API_KEY="..."                     # at least one key is needed
export XAI_API_KEY="..."                           # optional, used as fallback
export GEMINI_API_KEY="..."                        # optional, used as fallback
export PROVIDERS="claude,grok,gemini"              # order of preference
export PORT=8000

python app.py
```

Set `CLAUDE_MODEL`, `GROK_MODEL` or `GEMINI_MODEL` to change models. Check the provider's current model names before you rely on the defaults.

For anything beyond testing, run it under a real WSGI server, for example `gunicorn -w 2 -b 127.0.0.1:8000 app:app`.

## 3. Expose it over HTTPS

Alexa only calls HTTPS endpoints with a valid certificate. A tunnel gives you one without opening ports on your router:

```bash
# Cloudflare quick tunnel (URL changes each run; use a named tunnel for a fixed URL)
cloudflared tunnel --url http://127.0.0.1:8000
# or
ngrok http 8000
```

Put the host from that output into the endpoint URL in step 1.3.

## 4. Test

- In the Developer Console, open **Test**, enable testing, and type `ask what is the capital of Canada`.
- Then say "Alexa, open my assistant" or "Alexa, ask my assistant what time zone is Tokyo in" to any Echo on the same account.
- Health check: `curl http://127.0.0.1:8000/healthz`.

## Security notes

- Signature verification is on by default (`ALEXA_VERIFY=1`). It follows Amazon's documented check: the certificate URL must be on `s3.amazonaws.com/echo.api/`, the certificate must cover `echo-api.amazon.com` and be in date, the Signature-256 header must verify over the raw body, and the timestamp must be within 150 seconds. Keep `ALEXA_SKILL_ID` set too, so only your skill can call the server.
- Only set `ALEXA_VERIFY=0` for local testing with hand-made requests. Never expose the server with it off.
- The server listens on 127.0.0.1 only. The tunnel is the only way in.
- Anyone in earshot of the Echo can ask the skill questions. Don't use it to do anything that acts on accounts or devices.
- Keep the API keys out of git. Use a `.env` file you don't commit, or your shell environment.
