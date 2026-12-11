# Robesma — Server setup (Google Cloud e2-micro)

> **Note:** This is the **alternative** hosting path (~$3.65/month; the
> external IP is billed). For the permanent free ($0) setup see
> [`KURULUM.md`](KURULUM.md) → Oracle Cloud Always Free.

This guide installs the backend on an **always-on** Google Cloud VM. No
computer at home needs to stay on; the phone app connects over HTTPS.

- Time: ~20 minutes (mostly waiting)
- Cost: **~$3.65/month** — the VM (e2-micro) and 30 GB disk are in the free
  tier, but the **external IPv4 is not free** ($0.005/hour). Details and
  **$0 alternatives**: section 10.
- You need: a Google account, a card for verification, a free
  [DuckDNS](https://www.duckdns.org) account

> Technical summary: the `backend` container (FastAPI + python-roborock)
> publishes no port; only `caddy` listens on 80/443 and obtains the Let's
> Encrypt certificate automatically. The SQLite database (encrypted Roborock
> session + pairing) lives on a persistent Docker volume.

---

## 0. Fast path (if you know the ropes)

If the VM exists and your DuckDNS name points at the VM's IP:

```bash
sudo apt-get update && sudo apt-get install -y git
git clone https://<GITHUB_TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma && git remote set-url origin https://github.com/enesakin1/robesma.git
sudo bash deploy/setup.sh
```

The script does the rest. Below is the step-by-step version.

---

## 1. Create the virtual machine

[Google Cloud Console](https://console.cloud.google.com/) → **Compute Engine** →
**VM instances** → **Create instance**.

| Field | Value |
|---|---|
| Name | `robesma` |
| Region / Zone | `us-central1` / `us-central1-a` (free-tier regions: `us-west1`, `us-central1`, `us-east1`) |
| Machine type | **e2-micro** (2 shared vCPU, **1 GB RAM**) |
| Boot disk → OS | **Ubuntu** → **Ubuntu 24.04 LTS** (not Pro or Minimal) |
| Boot disk → Architecture | **x86/64** (AMD64) |
| Boot disk → Type / Size | **Standard persistent disk** / **30 GB** |
| Firewall | ☑ **Allow HTTP traffic** ☑ **Allow HTTPS traffic** |

> **OS / architecture:** Ubuntu 24.04 LTS + **x86/64**. `e2-micro` exists
> only on x86 (AMD64); if the console offers Arm, **do not pick it** (not in
> the free tier). Plain Ubuntu 24.04 LTS has the least friction and matches
> the Docker image's `python:3.12-slim` base.

**Static IP:** Reserve one so the address stays fixed (no waiting for the
DuckDNS updater). Cost: **$0.005/hour (~$3.65/month)** while attached to a
VM; reserved but unattached it is $0.01/hour (~$7.30/month). When you delete
the VM, release the IP too (*VPC network → IP addresses → Release*).

On first use you may be asked to enable the **Compute Engine API** → *Enable*.

> Prefer the `gcloud` CLI?
> ```bash
> gcloud compute instances create robesma \
>   --machine-type=e2-micro --zone=us-central1-a \
>   --image-family=ubuntu-2404-lts-amd64 --image-project=ubuntu-os-cloud \
>   --boot-disk-size=30GB --boot-disk-type=pd-standard \
>   --tags=http-server,https-server
> ```

---

## 2. Check the firewall

If "Allow HTTP/HTTPS" was ticked, the `default-allow-http` /
`default-allow-https` rules exist for **0.0.0.0/0 → tcp:80,443**; that is
enough.

Check: **VPC network → Firewall** should list both rules. Otherwise
**Create firewall rule**:

- Direction: **Ingress**, Targets: **All instances**, Source: `0.0.0.0/0`
- Protocols and ports: ☑ **tcp** → `80,443`

> `gcloud`:
> ```bash
> gcloud compute firewall-rules create robesma-web \
>   --allow tcp:80,tcp:443 --source-ranges 0.0.0.0/0
> ```

SSH (22) is managed by GCP already; you do not need to open it.

---

## 3. Free domain (DuckDNS)

Let's Encrypt does **not** issue certificates for bare IP addresses; you
need a name. DuckDNS is free:

1. https://www.duckdns.org → sign in with GitHub/Google
2. Add a subdomain such as `robesma` (e.g. `robesma.duckdns.org`)
3. Copy the **token** on the page (the setup script will ask)
4. Set `current ip` to the VM's static IP (or leave it blank; the script
   updates it every 5 minutes)

---

## 4. Connect and download the project

Console → **VM instances** → **SSH** on the `robesma` row → a terminal opens
in the browser.

> In the browser terminal, use the **clipboard** button at the top right to
> paste; `Ctrl+V` may not work.

Because the repo is **private**, you need a read-only GitHub token:

1. GitHub → *Settings* → *Developer settings* → *Personal access tokens* →
   **Fine-grained tokens** → *Generate new token*
2. Repository access: **Only select repositories** → `robesma`
3. Permissions → **Contents: Read-only**
4. Create it and copy the token (shown once)

On the server:

```bash
sudo apt-get update
sudo apt-get install -y git

git clone https://<TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma

# Remove the token from .git/config (important!):
git remote set-url origin https://github.com/enesakin1/robesma.git
```

> Cleaner alternative (SSH deploy key instead of a token):
> `ssh-keygen -t ed25519 -N "" -f ~/.ssh/robesma`, add `~/.ssh/robesma.pub`
> under GitHub *Settings → Deploy keys → Add deploy key* (read-only), put
> `Host github-robesma` / `HostName github.com` / `User git` /
> `IdentityFile ~/.ssh/robesma` in `~/.ssh/config`, and use
> `github-robesma:enesakin1/robesma.git` as the remote.

---

## 5. Run the installer

```bash
sudo bash ~/robesma/deploy/setup.sh
```

The script, in order:

1. Adds 1 GB of **swap** (a safety net for 1 GB RAM)
2. Installs **Docker** + compose
3. Generates **`deploy/.env`** (Fernet key + strong pairing code) — it asks:
   - Domain: `robesma.duckdns.org`
   - Email: for Let's Encrypt notices
   - DuckDNS token
4. Schedules the DuckDNS updater (every 5 minutes)
5. **ufw**: only 22, 80, 443
6. Builds the image and starts the `backend` + `caddy` services
7. Verifies HTTPS and prints a summary:

```
 Server address : https://robesma.duckdns.org
 Pairing code   : <long random code>
```

The first install takes 3–6 minutes (image build). If something fails:

```bash
cd ~/robesma/deploy
sudo docker compose ps
sudo docker compose logs --tail=50 caddy
sudo docker compose logs --tail=50 backend
```

---

## 6. Verify

Open this in your phone's browser (mobile data included):

```
https://robesma.duckdns.org/
```

Expected response:

```json
{"ok":true,"service":"robesma","version":"1.0.0"}
```

If nothing comes back, see section 9.

---

## 7. Pair the phone

1. Open the app (tap "Start" if you reinstalled it)
2. **Server address**: `https://robesma.duckdns.org`
3. **Pairing code**: the code from the setup output

Later, if needed:

```bash
sudo grep PAIRING_CODE ~/robesma/deploy/.env
```

The code is used only for the **first pairing**, and the server stores only
the token's SHA-256 hash. Do not share the code with anyone.

---

## 8. Day-to-day: updates, backups, logs

**Update** (when a new version lands on GitHub):

```bash
cd ~/robesma
git pull https://<TOKEN>@github.com/enesakin1/robesma.git main
cd deploy && sudo docker compose up -d --build
```

**Backup** (encrypted Roborock session + pairing):

```bash
sudo bash ~/robesma/deploy/backup.sh
# deploy/backups/robesma-<date>.db.gz  -> download it to your computer
```

To restore: stop the service, unpack the `.gz` into the volume
(`docker compose cp`), start the service. Without the **same
`APP_ENCRYPTION_KEY`** the file cannot be decrypted — keep `.env` somewhere
safe too.

**Logs:**

```bash
cd ~/robesma/deploy
sudo docker compose logs -f backend     # app (no secrets printed)
sudo docker compose logs -f caddy       # certificate / TLS
sudo docker compose restart backend
```

---

## 9. Troubleshooting

| Symptom | Cause / fix |
|---------|-------------|
| Site does not open in the browser, `curl` times out | tcp:80/443 blocked in the GCP firewall (section 2) or the static IP changed |
| `dig +short robesma.duckdns.org` does not return the VM IP | DuckDNS update: `sudo /usr/local/bin/duckdns-update` and `systemctl status duckdns-update.timer` |
| Caddy log shows an "obtain certificate" error | Port 80 blocked or the domain points at another IP. DNS propagation can take 1–5 minutes |
| `502 Bad Gateway` | `backend` is down: `sudo docker compose ps` + `logs backend`. Usually `.env` is missing/broken |
| `bind: address already in use` | 80/443 taken by another service: `sudo ss -tlnp \| grep -E ':80\|:443'` |
| App says "Cannot reach the server" | First open `https://<domain>/` on the phone. If it opens, double-check the address in the app (`https://`, no trailing `/`) |
| App says "The server did not reply in time" | Robot offline/cloud slow; not hosting (README troubleshooting) |
| `429` / "too many requests" | Rate limiting works; wait 15 minutes |
| Memory error while building | Check swap with `free -h`; `sudo swapon /swapfile`, then retry |
| Disk full | `df -h`, `sudo docker system prune -f` (check the backups folder) |
| Clock skew (TLS error) | `timedatectl` — `System clock synchronized: yes` is required |

---

## 10. Cost and the free tier

| Item | Free tier | Note |
|------|-----------|------|
| e2-micro VM | 1 per month | `us-west1`, `us-central1`, `us-east1` |
| Disk | 30 GB standard | Do not pick a larger disk |
| **External IPv4 (static)** | **❌ Only 1 hour/month** | **$0.005/hour ≈ $3.65/month** while attached; $0.01/hour ≈ $7.30/month while unattached |
| Egress traffic | ~1 GB/month (North America) | The app polls status every 20 s while open; normal use stays under the limit |

**Total: ~$3.65–4/month.** The free tier covers the VM and disk but **not
the external IP** (Google has billed in-use external IPv4 addresses since
2024).

### Alternatives if you really want $0

| Option | Monthly | Pros / cons |
|--------|---------|-------------|
| **Oracle Cloud Always Free** | **$0** | Public IP **included**, 10 TB/month egress. Cons: AMD micro is 1/8 OCPU + 1 GB RAM; Arm capacity is often full; Oracle may reclaim idle Always Free machines |
| Fly.io | ~$2–2.5 | Easiest setup, no server maintenance; not free |
| A computer at home | $0 | Must stay on; no remote access |

> The `deploy/` kit (Docker + Caddy + DuckDNS) works unchanged on Oracle;
> only the VM creation and firewall steps differ (Oracle Ubuntu images also
> block 80/443 via `iptables`).

**Set a budget alert** (one time, 1 minute): *Billing → Budgets & alerts →
Create budget* → Amount: `$5` → alerts at 50%/90%/100%. Expected bill is
~$3.65/month (external IP); this prevents surprises. If you delete the VM,
**release the IP too**, otherwise an idle reserved IP costs ~$7.30/month.

> Quotas and free-tier terms can change. After setup, check
> **Billing → Reports** for a few days.

---

## 11. Security notes

- Ports open to the internet: **22 (SSH), 80, 443**. The `backend` port
  (8080) is **closed** externally; only Caddy reaches it over the Docker
  network.
- TLS terminates at Let's Encrypt; app responses carry
  `Strict-Transport-Security`. The Android build rejects cleartext traffic.
- `deploy/.env` → `chmod 600`. It contains the Fernet key and pairing code.
  **Never commit it**; keep any backup encrypted.
- The Roborock session is Fernet-encrypted at rest; your password is never
  stored.
- Phone tokens are stored on the server only as SHA-256 hashes; every
  request is verified with `Authorization: Bearer`. Request rate is limited
  per IP (Caddy forwards the real client IP; a client-supplied
  `X-Forwarded-For` is ignored).
- Pairing works only on first setup. To switch phones: set
  `ALLOW_ADDITIONAL_PAIRING=true`, restart, pair, then set it back to
  `false`.
- Connect to the server by SSH only; password login is disabled (GCP
  default).

---

## 12. Verification status (honest note)

This deployment kit was **written and reviewed**, but it was not run on a
real GCP VM in this development environment (no Docker/GCP account here).
So:

- ✅ Docker image and `docker compose` configuration match the project files
- ✅ Caddy configuration and `X-Forwarded-For` behavior match the code
- ✅ Script syntax was checked
- ❓ First-install timing on a real VM, the Let's Encrypt certificate flow
  and GCP free-tier billing must be confirmed **in your environment**

If a step stalls during setup, share the `sudo docker compose logs` output
and we will fix it together.
