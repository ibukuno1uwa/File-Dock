# File Dock

A personal cloud storage app. Upload files of up to 100 MB, then find, preview, play and download them from any browser.

**Live site: [filedock.duckdns.org](https://filedock.duckdns.org)**

![The file list, with a photo open in the details panel](docs/images/files.png)

## Features

- **Large uploads that can resume.** Files over 10 MB are sent in parts. If the connection drops, Retry sends only the parts that are missing.
- **Built-in viewer.** Play video and audio, and open photos at full size, without downloading them first.
- **Private accounts.** Each user sees only their own files and gets 500 MB of storage.
- **Quick to use.** Search, sort, filter by type, select several files, drop files in to upload, and undo a delete.
- **Works on phones.**

<p>
  <img src="docs/images/grid.png" alt="Grid view with a preview for each type of file" width="72%">
  <img src="docs/images/phone.png" alt="The file list on a phone" width="22%">
</p>

## Built with

| Part | Tools |
|---|---|
| Backend | Java 25, Spring Boot 4, Spring Security, Spring Data JPA |
| Frontend | React 19, Vite |
| Data | PostgreSQL with Flyway migrations, Amazon S3 |
| Hosting | AWS EC2 (Ubuntu), Caddy for HTTPS, systemd |

## How it works

```mermaid
flowchart LR
    Browser -->|"HTTPS"| Caddy
    Caddy -->|"website"| React["React build"]
    Caddy -->|"/api"| Spring["Spring Boot"]
    Spring --> DB[("PostgreSQL")]
    Spring -->|"signs links, joins parts"| S3[("Amazon S3")]
    Browser <-->|"file contents, using signed links"| S3
```

File contents never pass through the backend. It checks who is asking, then gives the browser a link to S3 that works for five minutes. This keeps a small server fast, however large the files are.

### Uploading a large file

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as Spring Boot
    participant S as Amazon S3
    B->>A: Start an upload (name, type, size)
    A->>A: Check the user has room
    A->>S: Create a multipart upload
    A-->>B: File key and part size
    loop Each 10 MB part
        B->>A: Ask for a link to this part
        A-->>B: Signed link
        B->>S: Send the part
    end
    B->>A: Finish
    A->>S: Which parts arrived?
    A->>S: Join them
    A-->>B: The finished file
```

## Problems worth solving

**Trusting S3 instead of the browser.** The browser can be wrong about what it sent, or be tampered with. Before joining a file, the backend asks S3 which parts it has and refuses if any are missing. If the server stops between joining the parts and saving to the database, finishing again picks up where it left off.

**Two uploads racing for the last free space.** If two uploads check the storage limit at the same moment, both can see enough room and both get in. Each check now locks that user's database row, so uploads by the same user take turns. A test starts ten 100 MB uploads together and expects exactly five to be accepted. See [StorageLimit.java](backend/cloudstoragesystem/src/main/java/com/cloudstoragesystem/data/StorageLimit.java).

**Links that expire in the middle of a video.** The player fetches a new link and carries on from the same second. See [Viewer.jsx](frontend/src/Viewer.jsx).

**Slowing down password guessing without locking people out.** Failed logins are counted for each account and network address together, so someone guessing a password elsewhere cannot lock out its owner. See [LoginLimitFilter.java](backend/cloudstoragesystem/src/main/java/com/cloudstoragesystem/auth/LoginLimitFilter.java).

**No AWS keys on the server.** The server uses an IAM role that can only reach this app's bucket, and [the policy](deploy/aws/role-policy.json) lists just the actions it needs.

## Run it yourself

You need Java 25, Node.js, PostgreSQL, and an S3 bucket with AWS credentials that can use it.

1. **Create the database.**
   ```sql
   CREATE DATABASE cloudstorage;
   ```
2. **Add your settings.** In `backend/cloudstoragesystem`, copy `.env.example` to `.env` and fill in your database password.
3. **Let the browser upload to your bucket.** Apply [cors.json](deploy/aws/cors.json) to it. This allows uploads from `http://localhost:5173`.
4. **Start the backend.** Set these environment variables, then run it. The tables are created the first time it starts.
   ```powershell
   cd backend/cloudstoragesystem
   $env:AWS_PROFILE = "your-profile"
   $env:AWS_S3_BUCKET = "your-bucket"
   $env:AWS_S3_REGION = "your-region"
   ./mvnw spring-boot:run
   ```
5. **Start the frontend** in another terminal, then open http://localhost:5173.
   ```powershell
   cd frontend
   npm install
   npm run dev
   ```

### Tests

```powershell
cd backend/cloudstoragesystem
./mvnw test
```

The 38 tests cover accounts, uploads, storage limits and keeping users' files apart. They need the database from step 1, but never contact AWS.

## Deployment

[setup.sh](deploy/server/setup.sh) prepares a new Ubuntu server. After that, [deploy.ps1](deploy/deploy.ps1) runs the tests, builds the app and puts it online. If a new version does not start, the previous one is restored. The database is backed up to S3 every day and kept for 14 days.

## What's next

- Thumbnails for photos and videos
- Folders
- Password reset
