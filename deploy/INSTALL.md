# Robesma — Oracle Cloud Always Free setup ($0)

This guide installs the backend on an **Oracle Cloud Always Free** VM. No
computer at home needs to stay on; the phone app connects over HTTPS.

- Time: ~25 minutes (mostly waiting)
- Cost: **$0** — VM, up to 200 GB disk, a **public IPv4 address** and 10 TB/month
  egress traffic are all included in Always Free.
- You need: an Oracle Cloud account (card verification; you are not charged),
  a free [DuckDNS](https://www.duckdns.org) account, GitHub access.

> **Why Oracle?** On Google Cloud an e2-micro VM is free but its **external
> IPv4 is billed** (~$3.65/month). Oracle includes the public IP in Always
> Free. Google Cloud alternative: [`INSTALL-GCP.md`](INSTALL-GCP.md).

> Technical summary: the `backend` container (FastAPI + python-roborock)
> publishes no port; only `caddy` listens on 80/443 and obtains the Let's
> Encrypt certificate automatically. The SQLite database (encrypted Roborock
> session + pairing) lives on a persistent Docker volume.

---

## 0. Fast path (if you know the ropes)

If the VM exists, the Security List allows 80/443, and your DuckDNS name
points at the VM's IP:

```bash
sudo apt-get update && sudo apt-get install -y git
git clone https://<GITHUB_TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma && git remote set-url origin https://github.com/enesakin1/robesma.git
sudo bash deploy/setup.sh
```

The script does the rest (including Oracle's `iptables` rules). The sections
below explain every step.

---

## 1. Account and virtual machine

1. https://www.oracle.com/cloud/free/ → **Start for free**
2. Country/account details + **card verification** (usually a ~$1 temporary
   authorization, refunded). Pick a **home region**: for Europe, **Germany
   Central (Frankfurt)** or **Netherlands (Amsterdam)** are good choices;
   Always Free resources must be created in your home region.
3. Once the account is ready: **Compute → Instances → Create instance**

| Field | Value |
|---|---|
| Name | `robesma` |
| Placement | Home region, any Availability Domain |
| Image | **Canonical Ubuntu** → **24.04** |
| Shape | **VM.Standard.E2.1.Micro** (Always Free eligible) |
| Networking | **Create new VCN** (default) / **public subnet** |
| Public IPv4 | **Assign a public IPv4 address: Yes** |
| SSH keys | **Generate a key pair for me** → the private key downloads |

> **Shape choice:** `E2.1.Micro` (AMD, 1/8 OCPU, 1 GB RAM) is always free and
> plenty for this workload. `VM.Standard.A1.Flex` (Arm, 2 OCPU / 12 GB, Always
> Free) is stronger but often reports "Out of host capacity"; try it if you
> like, otherwise fall back to E2.1.Micro.

> **Important:** Stay with shapes labelled "Always Free eligible" and the
> default boot volume (~47 GB, inside the 200 GB Always Free quota).

Note the **Public IP address** once the instance is created.

---

## 2. Firewall (Security List)

Oracle has two layers: the **Security List** (cloud side) and the machine's
own `iptables` (the script handles that one).

**Security List:**

**Networking → Virtual Cloud Networks →** your VCN **→ Security Lists →
Default Security List → Add Ingress Rules**:

| Source | IP Protocol | Destination Port Range |
|--------|-------------|------------------------|
| `0.0.0.0/0` | TCP | `80` |
| `0.0.0.0/0` | TCP | `443` |

(The SSH/22 rule exists by default; leave it alone.)

---

## 3. Free domain (DuckDNS)

Let's Encrypt does not issue certificates for bare IP addresses, so you
need a name:

1. https://www.duckdns.org → sign in with GitHub/Google
2. Add a subdomain such as `robesma` (`robesma.duckdns.org`)
3. Copy the **token** (the setup script will ask for it)
4. Put the VM's public IP in `current ip` (or leave it blank; the script
   updates it every 5 minutes)

---

## 4. Connect and download the project

From Windows PowerShell, at the repo root (with Oracle's downloaded key):

```powershell
ssh -i ".\deploy\ssh\ssh-key-2026-10-19.key" ubuntu@<PUBLIC_IP>
```

> **Where should the key live?** You can keep the private key under
> `deploy/ssh/`; that folder is git-ignored and never enters the repo.
> Never commit the key. You may also keep it under `%USERPROFILE%\.ssh\`
> and adjust the path above.
>
> On Ubuntu images the user name is **`ubuntu`**. If you get an
> "UNPROTECTED PRIVATE KEY FILE" warning, tighten the file permissions:
> `icacls ".\deploy\ssh\ssh-key-....key" /inheritance:r /grant:r "$($env:USERNAME):(R)"`

Because the repo is **private**, you need a read-only GitHub token:

1. GitHub → *Settings* → *Developer settings* → *Personal access tokens* →
   **Fine-grained tokens** → *Generate new token*
2. Repository access: **Only select repositories** → `robesma`
3. Permissions → **Contents: Read-only**

On the server:

```bash
sudo apt-get update
sudo apt-get install -y git

git clone https://<TOKEN>@github.com/enesakin1/robesma.git ~/robesma
cd ~/robesma

# Remove the token from .git/config (important!):
git remote set-url origin https://github.com/enesakin1/robesma.git
```

> An SSH deploy key is cleaner: generate one with
> `ssh-keygen -t ed25519 -N "" -f ~/.ssh/robesma`, add
> `~/.ssh/robesma.pub` under GitHub *Settings → Deploy keys → Add deploy
> key* (read-only), put `Host github-robesma` / `HostName github.com` /
> `User git` / `IdentityFile ~/.ssh/robesma` in `~/.ssh/config`, and use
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
5. **Adds 22/80/443 permissions to Oracle's `iptables` rules** (the image
   blocks them) and persists them — on GCP/other servers it uses `ufw`
6. Builds the image and starts the `backend` + `caddy` services
7. Verifies HTTPS and prints a summary:

```
 Server address : https://robesma.duckdns.org
 Pairing code   : <long random code>
```

The first install takes 3–6 minutes. If something fails:

```bash
cd ~/robesma/deploy
sudo docker compose ps
sudo docker compose logs --tail=50 caddy
sudo docker compose logs --tail=50 backend
sudo iptables -S INPUT | head -20
```

---

## 6. Verify

From your phone's browser (mobile data included):

```
https://robesma.duckdns.org/
```

Expected:

```json
{"ok":true,"service":"robesma","version":"1.0.0"}
```

---

## 7. Pair the phone

1. Open the app → **Server address**: `https://robesma.duckdns.org`
2. **Pairing code**:

```bash
sudo grep PAIRING_CODE ~/robesma/deploy/.env
```

3. Sign in with your Roborock email (the code arrives by email).

The code is used only for the **first pairing**; keep it secret.

---

## 8. Updates, backups, logs

```bash
# Update
cd ~/robesma
git pull https://<TOKEN>@github.com/enesakin1/robesma.git main
cd deploy && sudo docker compose up -d --build

# Backup (encrypted session + pairing)
sudo bash ~/robesma/deploy/backup.sh

# Logs
cd ~/robesma/deploy
sudo docker compose logs -f backend
sudo docker compose logs -f caddy
sudo docker compose restart backend
```

Download the backup to your own computer. Restoring requires the **same
`APP_ENCRYPTION_KEY`**; store `.env` somewhere safe too.

---

## 9. Troubleshooting

| Symptom | Cause / fix |
|---------|-------------|
| Site unreachable, `curl` times out | 80/443 missing from the **Security List** (section 2) or blocked by the machine's `iptables`: `sudo iptables -S INPUT`; `sudo iptables -I INPUT 1 -p tcp --dport 80 -j ACCEPT` + `sudo netfilter-persistent save` |
| `dig +short robesma.duckdns.org` shows a wrong IP | `sudo /usr/local/bin/duckdns-update`; `systemctl status duckdns-update.timer` |
| Caddy "obtain certificate" error | Port 80 blocked or DNS points elsewhere; wait 1–5 minutes |
| `502 Bad Gateway` | `backend` is down: `docker compose ps` + `logs backend` (usually an `.env` problem) |
| `bind: address already in use` | `sudo ss -tlnp \| grep -E ':80\|:443'` |
| "Out of host capacity" while creating the instance | A1 (Arm) quota is full → pick **E2.1.Micro** or another Availability Domain |
| Oracle account "under review" / card rejected | Try a different card/country or wait a few hours (Oracle verification is sometimes manual) |
| App says "Cannot reach the server" | First open `https://<domain>/` on the phone; enter the address with `https://` and no trailing `/` |
| `429` / "too many requests" | Rate limiting; wait 15 minutes |
| Memory error while building | `free -h`, `sudo swapon /swapfile` |
| Disk full | `df -h`, `sudo docker system prune -f` |

---

## 10. Cost and Always Free limits

| Item | Always Free | Note |
|------|-------------|------|
| AMD micro VM | 2 instances | `VM.Standard.E2.1.Micro` (1/8 OCPU, 1 GB) |
| Arm Ampere A1 | 2 OCPU / 12 GB total | Capacity is often full |
| Block volume | 200 GB total | Boot volume + extra volumes |
| Public IPv4 | **Included** | Reserved public IP is free too |
| Egress traffic | 10 TB/month | Far above our usage |

**Total: $0/month.** Still:

- Pick only **"Always Free eligible"** shapes/disks, or you will be charged.
- Oracle **may reclaim an idle Always Free machine** (low CPU/network use
  for 7 days). That is a known free-tier risk. Recreating the machine takes
  ~10 minutes; data returns from the `deploy/backup.sh` backup. The app's
  persistent MQTT connection keeps idle time low.
- Check the **"Always Free"** tag on the billing page; do not create paid
  resources.

---

## 11. Security notes

- Ports open to the internet: **22 (SSH), 80, 443**. The `backend` port
  (8080) is **closed** externally; only Caddy reaches it over the Docker
  network.
- TLS terminates at Let's Encrypt; responses carry
  `Strict-Transport-Security`.
- `deploy/.env` → `chmod 600`; the Fernet key and pairing code live there.
  **Never commit it.**
- `deploy/ssh/` is reserved for the local SSH private key and is
  git-ignored. Never add the key file to the repo; keep its permissions
  tight.
- The Roborock session is Fernet-encrypted at rest; your password is
  never stored.
- Phone tokens are stored on the server only as SHA-256 hashes; rate
  limiting is per IP and a client-supplied `X-Forwarded-For` is ignored.
- Pairing works only on first setup. To switch phones: set
  `ALLOW_ADDITIONAL_PAIRING=true` → restart → pair → set it back to `false`.

---

## 12. Verification status (honest note)

This kit was verified end-to-end on a real Oracle VM
(`VM.Standard.E2.1.Micro`, Ubuntu 24.04): Docker + Caddy installed, the
Let's Encrypt certificate was issued, `GET /` returned
`200 {"ok":true,...}`, a protected endpoint without a token returned
`401`, the backend reported `healthy`, only 80/443 were listening, and
1 GB swap was active.

If you get stuck during setup, share the output of
`sudo docker compose logs` and `sudo iptables -S INPUT`.
