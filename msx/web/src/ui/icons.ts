// Own 24×24 line icons, one stroke weight.
var P: { [k: string]: string } = {
  radio: '<rect x="3" y="8.500" width="18" height="12" rx="3"/><path d="m7 8.500 10-5M14 12.500h4M14 16h4"/><circle cx="8.500" cy="14.500" r="2.800"/>',
  home: '<path d="M4 11.2 12 4.5l8 6.7V19a1.5 1.5 0 0 1-1.5 1.5h-4v-5.5h-5v5.5h-4A1.5 1.5 0 0 1 4 19z"/>',
  tv: '<rect x="3" y="6.5" width="18" height="12.5" rx="3"/><path d="m8.5 3 3.5 3.5L15.500 3"/>',
  guide: '<rect x="3.500" y="5" width="17" height="15.500" rx="3"/><path d="M3.500 10h17M8 3v4M16 3v4M8 14h3M14 14h2M8 17h2"/>',
  film: '<rect x="3.500" y="4" width="17" height="16" rx="3"/><path d="M8 4v16M16 4v16M3.500 9H8M3.500 15H8M16 9h4.500M16 15h4.500"/>',
  series: '<rect x="3.500" y="9" width="17" height="11.500" rx="3"/><path d="M6 6h12M8.500 3h7"/>',
  heart: '<path d="M12 20s-7.500-4.600-7.500-10.200A4.300 4.300 0 0 1 12 7.200a4.300 4.300 0 0 1 7.500 2.600C19.500 15.400 12 20 12 20z"/>',
  search: '<circle cx="11" cy="11" r="6.500"/><path d="m16 16 4.500 4.500"/>',
  gear: '<path d="M4 7h9M17 7h3M4 17h3M11 17h9"/><circle cx="15" cy="7" r="2.200"/><circle cx="9" cy="17" r="2.200"/>',
  play: '<path d="M8 5.200v13.600a.8.8 0 0 0 1.200.7l10.600-6.800a.8.8 0 0 0 0-1.400L9.200 4.500A.8.8 0 0 0 8 5.200z" fill="currentColor"/>',
  pause: '<path d="M8.500 5v14M15.500 5v14" stroke-width="3.200"/>',
  back: '<path d="M15 5l-7 7 7 7"/>', next: '<path d="m9 5 7 7-7 7"/>',
  up: '<path d="m5 15 7-7 7 7"/>', down: '<path d="m5 9 7 7 7-7"/>',
  rw: '<path d="M4.500 12a7.500 7.500 0 1 0 2.400-5.500"/><path d="M4.500 4v4h4"/>', ff: '<path d="M19.500 12a7.500 7.500 0 1 1-2.400-5.500"/><path d="M19.500 4v4h-4"/>',
  list: '<path d="M8.500 6.500H20M8.500 12H20M8.500 17.500H20"/><path d="M4 6.500h.01M4 12h.01M4 17.500h.01" stroke-width="2.800"/>',
  audio: '<path d="M4 10v4h3.500L12 18V6l-4.500 4z"/><path d="M15.500 9a4.200 4.200 0 0 1 0 6M18 6.500a7.700 7.700 0 0 1 0 11"/>',
  subs: '<rect x="3" y="5" width="18" height="14" rx="3"/><path d="M7 14.500h5M15 14.500h2M7 11h2M12 11h5"/>',
  size: '<path d="M4 9V6.500A1.500 1.500 0 0 1 5.500 5H9M15 5h3.500A1.500 1.500 0 0 1 20 6.500V9M20 15v2.500a1.500 1.500 0 0 1-1.500 1.500H15M9 19H5.500A1.500 1.500 0 0 1 4 17.500V15"/>',
  quality: '<path d="M4 18V13M9.300 18V9.500M14.700 18v-6M20 18V5.500"/>',
  engine: '<circle cx="12" cy="12" r="8.500"/><path d="m10.200 8.800 5 3.200-5 3.200z" fill="currentColor"/>',
  out: '<path d="M13 5h6v6M19 5l-8 8"/><path d="M17 14v3.500a1.500 1.500 0 0 1-1.500 1.500h-9A1.500 1.500 0 0 1 5 17.500v-9A1.500 1.500 0 0 1 6.500 7H10"/>',
  info: '<circle cx="12" cy="12" r="8.500"/><path d="M12 11v5M12 8h.01"/>',
  plus: '<path d="M12 5v14M5 12h14"/>', trash: '<path d="M5 7h14M10 7V4.500h4V7M7 7l.8 12.500h8.400L17 7"/>',
  refresh: '<path d="M19.500 12a7.500 7.500 0 1 1-2.200-5.300M19.500 4v4h-4"/>', check: '<path d="m5 12.500 4.500 4.500L19 7.500"/>',
  user: '<circle cx="12" cy="8.500" r="4"/><path d="M4.500 20c.8-3.800 3.800-5.500 7.500-5.500s6.700 1.700 7.500 5.500"/>',
  close: '<path d="m6 6 12 12M18 6 6 18"/>', lock: '<rect x="5" y="10.500" width="14" height="9.500" rx="2.500"/><path d="M8.500 10.500V8a3.500 3.500 0 0 1 7 0v2.500"/>',
  star: '<path d="m12 4 2.500 5.200 5.500.8-4 4 .9 5.700L12 17l-4.900 2.700L8 14 4 10l5.500-.8z" fill="currentColor"/>',
  archive: '<path d="M12 7.500V12l3 2"/><path d="M4.500 12a7.500 7.500 0 1 0 2.200-5.300M4.500 4v4h4"/>', phone: '<rect x="7" y="3" width="10" height="18" rx="2.500"/><path d="M11 18h2"/>',
  file: '<path d="M7 3.500h7l4 4V19a1.500 1.500 0 0 1-1.500 1.500h-9.500A1.500 1.500 0 0 1 5.500 19V5A1.500 1.500 0 0 1 7 3.500z"/><path d="M14 3.500V8h4"/>'
};
export function icon(name: string, cls?: string): HTMLElement {
  var s = document.createElement("span");
  s.className = "ic" + (cls ? " " + cls : "");
  s.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">' + (P[name] || "") + "</svg>";
  return s;
}
