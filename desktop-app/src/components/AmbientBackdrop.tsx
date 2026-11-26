export function AmbientBackdrop() {
  return (
    <div
      aria-hidden="true"
      className="fixed inset-0 overflow-hidden pointer-events-none select-none z-0"
      style={{ backgroundColor: "var(--bg-canvas)" }}
    >
      {/* Top-left primary aurora pool */}
      <div
        className="absolute -top-36 -left-32 w-[620px] h-[620px] rounded-full orb-animate-1"
        style={{
          background: "radial-gradient(circle, var(--orb-1) 0%, transparent 70%)",
          filter: "blur(90px)",
        }}
      />

      {/* Mid-right secondary aurora pool */}
      <div
        className="absolute top-[18%] -right-40 w-[640px] h-[640px] rounded-full orb-animate-2"
        style={{
          background: "radial-gradient(circle, var(--orb-2) 0%, transparent 72%)",
          filter: "blur(100px)",
        }}
      />

      {/* Bottom-center tertiary glow */}
      <div
        className="absolute -bottom-48 left-[24%] w-[680px] h-[540px] rounded-full orb-animate-3"
        style={{
          background: "radial-gradient(circle, var(--orb-3) 0%, transparent 72%)",
          filter: "blur(110px)",
        }}
      />

      {/* Soft depth vignette */}
      <div
        className="absolute inset-0"
        style={{
          background:
            "radial-gradient(120% 90% at 50% 10%, transparent 45%, rgba(0, 0, 0, 0.22) 100%)",
        }}
      />

      {/* Micro-grain overlay to keep glass gradients silky */}
      <svg
        className="absolute inset-0 w-full h-full opacity-[0.028]"
        xmlns="http://www.w3.org/2000/svg"
      >
        <filter id="glass-micro-grain">
          <feTurbulence
            type="fractalNoise"
            baseFrequency="0.82"
            numOctaves="2"
            stitchTiles="stitch"
          />
        </filter>
        <rect width="100%" height="100%" filter="url(#glass-micro-grain)" />
      </svg>
    </div>
  );
}
