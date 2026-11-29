let instruments = [];
let currentUserRole='';
let currentUserInstitutionId=null;

function renderInstruments() {
  const search = document.querySelector('#instrument-search').value.trim().toLowerCase();
  const category = document.querySelector('#category-filter').value;
  const status = document.querySelector('#status-filter').value;
  const filtered = instruments.filter(item => {
    const matchesSearch = `${item.name} ${item.category} ${item.location} ${item.description}`.toLowerCase().includes(search);
    const normalizedStatus=String(item.status||'').toLowerCase().replaceAll('_',' ');
    return matchesSearch && (category === 'all' || item.category === category) && (status === 'all' || normalizedStatus === status.toLowerCase());
  });
  const grid = document.querySelector('#instrument-grid');
  grid.replaceChildren();
  document.querySelector('#catalog-message').textContent = filtered.length ? `${filtered.length} instrument${filtered.length === 1 ? '' : 's'} shown` : 'No instruments match those filters.';
  for (const item of filtered) {
    const card = document.createElement('article');
    card.className = 'instrument-card';
    card.dataset.equipmentId=item.id;
    const top = document.createElement('div');
    top.className = 'instrument-card-top';
    const icon = document.createElement('span');
    icon.className = 'instrument-icon';
    icon.textContent = '⚗';
    const categoryLabel = document.createElement('span');
    categoryLabel.className = 'instrument-category';
    categoryLabel.textContent = item.category;
    const badge = document.createElement('span');
    badge.className = `instrument-status ${item.status.toLowerCase().replaceAll(' ', '-')}`;
    badge.textContent = item.status;
    top.append(icon, categoryLabel, badge);
    const name = document.createElement('h2');
    name.textContent = item.name;
    const description = document.createElement('p');
    description.className = 'instrument-description';
    description.textContent = item.description;
    const location = document.createElement('div');
    location.className = 'instrument-location';
    location.innerHTML = '<span aria-hidden="true">⌖</span>';
    const locationText = document.createElement('span');
    locationText.textContent = item.location;
    location.append(locationText);
    card.append(top, name, description, location);
    if(item.specifications){const specs=document.createElement('p');specs.className='instrument-description';specs.textContent=`Specifications: ${item.specifications}`;card.append(specs);}
    if(['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN'].includes(currentUserRole)&&currentUserInstitutionId!=null&&Number(item.ownerInstitutionId)===Number(currentUserInstitutionId)){const report=document.createElement('a');report.className='book-equipment-link';report.href=`/maintenance.html?equipmentId=${encodeURIComponent(item.id)}`;report.textContent='Report a problem';card.append(report);}
    if (['available','booked'].includes(item.status.toLowerCase())&&['RESEARCHER_STUDENT','DEPARTMENT_HEAD'].includes(currentUserRole)) {
      const book = document.createElement('a');
      book.className = 'book-equipment-link';
      book.href = `/bookings.html?equipmentId=${encodeURIComponent(item.id)}`;
      book.textContent = 'Book this equipment';
      card.append(book);
    }
    grid.append(card);
  }
}

async function loadInstruments() {
  const cacheKey = 'labresource.instrument-catalog.v1';
  let hasCachedCatalog = false;
  try {
    const cached = JSON.parse(sessionStorage.getItem(cacheKey) || 'null');
    if (Array.isArray(cached) && cached.length) {
      instruments = cached;
      hasCachedCatalog = true;
      renderCatalog();
      document.querySelector('#catalog-message').textContent = 'Showing the last loaded catalog while checking for updates…';
    }
  } catch { /* Ignore an unavailable or invalid browser cache. */ }

  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 8000);
  try {
    const response = await fetch('/api/instruments', { signal: controller.signal });
    if (response.status === 401) { window.location.replace('/'); return; }
    if (!response.ok) throw new Error(`Catalog request failed (${response.status}).`);
    instruments = await response.json();
    try { sessionStorage.setItem(cacheKey, JSON.stringify(instruments)); } catch { /* Cache is optional. */ }
    renderCatalog();
  } catch (error) {
    if (!hasCachedCatalog) throw new Error(error.name === 'AbortError'
      ? 'The catalog request timed out. Check that PostgreSQL is running, then reload.'
      : 'Could not load the instrument catalog. Check that PostgreSQL is running, then reload.');
    document.querySelector('#catalog-message').textContent = 'Showing the last loaded catalog. The latest catalog could not be reached.';
  } finally {
    clearTimeout(timeout);
  }
}

function renderCatalog() {
  document.querySelector('#instrument-count').textContent = instruments.length;
  const select = document.querySelector('#category-filter');
  select.replaceChildren(new Option('All categories', 'all'));
  for (const category of [...new Set(instruments.map(item => item.category))].sort()) {
    select.append(new Option(category, category));
  }
  renderInstruments();
}

document.querySelector('#instrument-search').addEventListener('input', renderInstruments);
document.querySelector('#category-filter').addEventListener('change', renderInstruments);
document.querySelector('#status-filter').addEventListener('change', renderInstruments);

async function initializeDashboard() {
  try {
    const response = await fetch('/api/auth/me');
    let user=null;
    if(response.ok){const data=await response.json();user=data.user;}
    else if(response.status===401){
      const adminResponse=await fetch('/api/admin/session');
      if(!adminResponse.ok){window.location.replace('/');return;}
      const adminSession=await adminResponse.json();
      if(adminSession.authenticated!==true){window.location.replace('/');return;}
      currentUserRole='SYSTEM_ADMIN';
      document.querySelector('#user-name').textContent='Administrator';
      document.querySelector('#nav-user').textContent='System Administrator';
      document.querySelector('#user-email').textContent='System Administrator';
      document.querySelector('#analytics-nav').hidden=false;
      document.querySelector('#partnership-nav').hidden=false;
      document.querySelector('#utilization-nav').hidden=false;
      document.querySelector('#waitlist-nav').hidden=true;
      document.querySelector('#approvals-nav').hidden=false;
      document.querySelector('#admin-dashboard-nav').hidden=false;
      await loadInstruments();
      return;
    } else throw new Error('Could not verify your sign-in. Reload the page to try again.');
    if(!user)throw new Error('Could not verify your sign-in. Reload the page to try again.');
    currentUserRole=user.role;
    currentUserInstitutionId=user.institutionId;
    document.querySelector('#user-name').textContent = user.name.split(' ')[0];
    document.querySelector('#nav-user').textContent = user.name;
    const institutionAdmin=user.role==='INSTITUTION_ADMIN';
    document.querySelector('#analytics-nav').hidden = !institutionAdmin;
    document.querySelector('#partnership-nav').hidden = !institutionAdmin;
    document.querySelector('#utilization-nav').hidden = !['INSTITUTION_ADMIN','LAB_MANAGER','DEPARTMENT_HEAD'].includes(user.role);
    document.querySelector('#waitlist-nav').hidden = !['RESEARCHER_STUDENT','DEPARTMENT_HEAD'].includes(user.role);
    document.querySelector('#approvals-nav').hidden = !['INSTITUTION_ADMIN','LAB_MANAGER'].includes(user.role);
    document.querySelector('#admin-dashboard-nav').hidden = !['INSTITUTION_ADMIN','LAB_MANAGER'].includes(user.role);
    document.querySelector('#user-email').textContent = user.email;
    await loadInstruments();
    if(currentUserRole!=='SYSTEM_ADMIN')await loadMaintenanceBadges();
  } catch (error) {
    document.querySelector('#catalog-message').textContent = error.message || 'Could not load dashboard data.';
  }
}

initializeDashboard();

async function loadMaintenanceBadges(){try{const response=await fetch('/api/maintenance/equipment/status');if(!response.ok)return;const equipment=await response.json();for(const item of equipment){const card=document.querySelector(`.instrument-card[data-equipment-id="${CSS.escape(String(item.equipment_id))}"]`);if(!card)continue;if(item.equipment_status==='UNDER_MAINTENANCE'){const banner=document.createElement('p');banner.className='maintenance-status-banner';banner.textContent=`Under maintenance${item.expected_end_at?` · expected until ${new Date(item.expected_end_at).toLocaleString()}`:''}`;card.append(banner);}if(item.next_due_date){const due=document.createElement('p');due.className='maintenance-due-note';due.textContent=`Next preventive maintenance · ${item.next_due_date}`;card.append(due);}}}catch{/* Maintenance indicators are supplementary to the equipment catalog. */}}

document.querySelector('#logout').addEventListener('click', async () => {
  await fetch('/api/auth/logout', { method: 'POST' });
  window.location.replace('/');
});
