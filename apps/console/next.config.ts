import type { NextConfig } from "next";

const control = process.env.LOOM_CONTROL_URL ?? "http://localhost:8080";

const nextConfig: NextConfig = {
  reactStrictMode: true,
  poweredByHeader: false,
  async rewrites() {
    return [
      {
        source: "/api/:path*",
        destination: `${control}/v1/:path*`,
      },
    ];
  },
};

export default nextConfig;
