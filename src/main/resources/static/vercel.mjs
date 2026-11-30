const backend = process.env.RENDER_BACKEND_URL?.trim().replace(/\/+$/, "");

if (!backend || !backend.startsWith("https://")) {
  throw new Error("Set RENDER_BACKEND_URL in Vercel to the HTTPS URL of the Render backend.");
}

export const config = {
  framework: null,
  buildCommand: null,
  outputDirectory: ".",
  rewrites: [
    {
      source: "/api/:path*",
      destination: `${backend}/api/:path*`,
    },
  ],
};
