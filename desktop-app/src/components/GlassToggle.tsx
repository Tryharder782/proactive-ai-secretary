interface GlassToggleProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label: string;
  description?: string;
  disabled?: boolean;
}

export function GlassToggle({
  checked,
  onChange,
  label,
  description,
  disabled = false,
}: GlassToggleProps) {
  return (
    <label
      className={`flex items-center justify-between gap-3 p-3 glass-elevated ${
        disabled ? "opacity-50 cursor-not-allowed" : "cursor-pointer"
      }`}
    >
      <div className="min-w-0">
        <div className="text-xs font-medium" style={{ color: "var(--text-primary)" }}>
          {label}
        </div>
        {description && (
          <div className="text-[11px] mt-0.5" style={{ color: "var(--text-muted)" }}>
            {description}
          </div>
        )}
      </div>

      <button
        type="button"
        role="switch"
        aria-checked={checked}
        disabled={disabled}
        onClick={() => {
          if (!disabled) onChange(!checked);
        }}
        className="relative w-10 h-5.5 rounded-full shrink-0 transition-all cursor-pointer border"
        style={{
          backgroundColor: checked ? "var(--accent-primary)" : "var(--glass-input-bg)",
          borderColor: checked ? "var(--accent-primary)" : "var(--glass-border-strong)",
          boxShadow: checked ? "var(--accent-glow)" : "inset 0 1px 2px rgba(0, 0, 0, 0.25)",
        }}
      >
        <span
          className="block w-4 h-4 rounded-full transition-transform duration-150"
          style={{
            backgroundColor: checked ? "var(--on-accent)" : "var(--text-secondary)",
            transform: checked ? "translateX(20px)" : "translateX(2px)",
          }}
        />
      </button>
    </label>
  );
}
