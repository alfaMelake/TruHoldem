/** The look the admin pages share: headers, panels, tables of rows, banners. */
export const ADMIN_PAGE_STYLES = `
    :host { display: block; }
    .page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap; margin-bottom: var(--space-4); }
    h1 { margin: 0; font-size: var(--text-xl); color: var(--text-primary); }
    h2 { margin: 0 0 var(--space-3); font-size: var(--text-md); color: var(--text-primary); display: flex; align-items: baseline; gap: var(--space-2); }
    .muted { color: var(--text-muted); }
    .small { font-size: var(--text-xs); font-weight: var(--weight-normal); }
    .numeric { font-variant-numeric: tabular-nums; }
    .panel { padding: var(--space-4); margin-bottom: var(--space-4); }
    .state { display: flex; justify-content: center; padding: var(--space-10); }
    .banner { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; padding: var(--space-3) var(--space-4);
      border-radius: var(--radius-md); margin-bottom: var(--space-4); font-size: var(--text-sm); }
    .banner.danger { background: var(--danger-dim); color: var(--danger); }
    .banner.warning { background: var(--warning-dim); color: var(--warning); }
    .banner.ok { background: var(--success-dim); color: var(--success); }
    dt { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; letter-spacing: 0.05em; }
    dd { margin: 0; color: var(--text-primary); font-size: var(--text-sm); }
    .rows { display: flex; flex-direction: column; gap: 2px; }
    .row { display: grid; gap: var(--space-3); align-items: center; padding: var(--space-2) var(--space-3);
      border-radius: var(--radius-sm); background: var(--fill-subtle); color: var(--text-primary); font-size: var(--text-sm);
      text-decoration: none; min-width: 0; }
    a.row:hover { background: var(--fill-muted); }
    .row.head { background: none; color: var(--text-muted); font-size: var(--text-2xs); text-transform: uppercase; letter-spacing: 0.05em; }
    .row > * { min-width: 0; overflow: hidden; text-overflow: ellipsis; }
    .name { display: flex; flex-direction: column; }
    .num { text-align: right; }
    .status { padding: 1px var(--space-2); border-radius: var(--radius-pill); background: var(--fill-muted); color: var(--text-secondary);
      font-size: var(--text-2xs); font-weight: var(--weight-semibold); text-transform: uppercase; white-space: nowrap; }
    .status[data-status="REGISTERING"], .status[data-status="LATE_REGISTRATION"] { background: var(--success-dim); color: var(--success); }
    .status[data-status="RUNNING"], .status[data-status="ON_BREAK"], .status[data-status="FINAL_TABLE"], .status[data-status="HEADS_UP"] { background: var(--info-dim); color: var(--info); }
    .status[data-status="PAUSED"] { background: var(--warning-dim); color: var(--warning); }

    /* Wallet requests and cash tables. Status colours mean state only, always with the word. */
    .status[data-status="PENDING"] { background: var(--warning-dim); color: var(--warning); }
    .status[data-status="APPROVED"], .status[data-status="PROCESSING"], .status[data-status="WAITING"] { background: var(--info-dim); color: var(--info); }
    .status[data-status="COMPLETED"], .status[data-status="OK"] { background: var(--success-dim); color: var(--success); }
    .status[data-status="REJECTED"], .status[data-status="FAILED"], .status[data-status="REVERSED"],
    .status[data-status="ISSUES"], .status[data-status="ERROR"] { background: var(--danger-dim); color: var(--danger); }
    .mode { padding: 1px var(--space-2); border-radius: var(--radius-pill); font-size: var(--text-2xs); font-weight: var(--weight-semibold);
      white-space: nowrap; border: 1px solid var(--border-muted); color: var(--text-secondary); }
    .mode[data-mode="REAL"] { border-color: var(--border-accent); color: var(--text-primary); }

    .toolbar { display: flex; align-items: flex-end; gap: var(--space-3); flex-wrap: wrap; margin-bottom: var(--space-4); }
    .field { display: flex; flex-direction: column; gap: var(--space-1); min-width: 0; }
    .field-label { color: var(--text-muted); font-size: var(--text-xs); }
    .field-hint { color: var(--text-muted); font-size: var(--text-xs); }
    .actions { display: flex; gap: var(--space-2); flex-wrap: wrap; align-items: center; }
    .tiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 10.5rem), 1fr)); gap: var(--space-3); margin-bottom: var(--space-4); }
    .tile { display: flex; flex-direction: column; gap: 2px; padding: var(--space-3) var(--space-4); min-width: 0; }
    .tile-label { color: var(--text-muted); font-size: var(--text-xs); }
    .tile-value { color: var(--text-primary); font-size: var(--text-xl); font-weight: var(--weight-semibold); overflow-wrap: anywhere; }
    .tile-sub { color: var(--text-secondary); font-size: var(--text-xs); }
    .charts { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 26rem), 1fr)); gap: var(--space-4);
      margin-bottom: var(--space-4); }
    .charts .panel { margin-bottom: 0; }
    .kv { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 11rem), 1fr)); gap: var(--space-3); margin: 0; }
    .pager { display: flex; align-items: center; justify-content: flex-end; gap: var(--space-2); margin-top: var(--space-3); font-size: var(--text-sm); }
    .section-gap { margin-top: var(--space-4); }
    .mono { font-family: var(--font-numeric); font-size: var(--text-xs); }
    .up { color: var(--success); }
    .down { color: var(--danger); }
  `;
