# Calibration file storage setup

The Maintenance Center stores calibration certificates, equipment manuals, and optional maintenance reports in a private S3-compatible bucket. PostgreSQL stores only the file reference and metadata. The API checks file content, limits uploads to 10 MB, and issues private view links that expire after 10 minutes.

The project has no previous S3 or Cloudinary provider configured, so this implementation uses S3 Signature Version 4. Create a private bucket and grant the app credentials only the object read, write, and delete permissions it needs. Set these PowerShell variables in the same terminal before starting Spring Boot:

```powershell
$env:FILE_STORAGE_PROVIDER = "s3"
$env:S3_BUCKET = "your-private-bucket-name"
$env:AWS_REGION = "ap-south-1"
$env:AWS_ACCESS_KEY_ID = "your-access-key"
$env:AWS_SECRET_ACCESS_KEY = "your-secret-key"
```

For temporary credentials, also set `AWS_SESSION_TOKEN`. For another S3-compatible service, set `S3_ENDPOINT` to its HTTPS endpoint. Do not make the bucket public. Upload and link requests return a storage configuration error until the bucket and credentials are available.

## Postman

Import `postman/Milestone-3-Session-2.postman_collection.json`. Set the manager and technician email/password variables, equipment and technician IDs, and calibration dates. Run the **Institution Manager** folder first, then the **Assigned Technician** folder. In the private file storage folder, select a local PDF, PNG, or JPEG file for each upload request. The app and PostgreSQL must be running, and the process must have the S3 variables above to exercise upload and link requests.
