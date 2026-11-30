# Calibration and maintenance file storage

For local demonstrations, the app uses private local file storage by default. It does not require AWS, a cloud bucket, a paid service, or additional PowerShell variables. PostgreSQL stores only the file reference and metadata; the file bytes are saved under `uploads/private/` in the project directory. This folder is excluded from Git.

The same APIs support calibration certificates, equipment manuals/documents, and maintenance reports. The backend enforces a 10 MB limit and checks that the file content matches PDF, PNG, or JPEG. Viewing a file requires an authenticated, authorized account and a signed link that expires after 10 minutes. The local download endpoint is not exposed as a public static file directory.

## Run locally

Start PostgreSQL and the Spring Boot app as usual. The default provider is `local`:

```powershell
$env:FILE_STORAGE_PROVIDER = "local"
$env:FILE_STORAGE_LOCAL_DIRECTORY = ".\uploads\private"
.\mvnw.cmd spring-boot:run
```

The directory is created when the first file is uploaded. To store files elsewhere, set `FILE_STORAGE_LOCAL_DIRECTORY` to an absolute path writable by the account running Spring Boot. Do not commit uploaded files or place the storage directory under `src/main/resources/static`.

## Optional S3-compatible storage

S3 mode remains available if a private bucket is configured. This is optional for the demo. Use credentials restricted to object read, write, and delete operations, and keep the bucket private:

```powershell
$env:FILE_STORAGE_PROVIDER = "s3"
$env:S3_BUCKET = "your-private-bucket-name"
$env:AWS_REGION = "ap-south-1"
$env:AWS_ACCESS_KEY_ID = "your-access-key"
$env:AWS_SECRET_ACCESS_KEY = "your-secret-key"
.\mvnw.cmd spring-boot:run
```

For temporary credentials, also set `AWS_SESSION_TOKEN`. For an S3-compatible service, set `S3_ENDPOINT` to its HTTPS endpoint. Never commit credentials.

## Postman demonstration

Import `postman/Milestone-3-Session-2.postman_collection.json`. Set the manager and technician email/password variables, equipment and technician IDs, and calibration dates. Run **Institution Manager** first, then **Assigned Technician**. In the file storage requests, select a local PDF, PNG, or JPEG file. No cloud configuration is needed when `FILE_STORAGE_PROVIDER=local`.
