const emailInput = document.querySelector('#admin-email');
const passwordInput = document.querySelector('#admin-password');
const loginPanel = document.querySelector('#admin-login-panel');
const adminContent = document.querySelector('#admin-content');
const loginButton = document.querySelector('#admin-login');
const logoutButton = document.querySelector('#admin-logout');
const loadButton = document.querySelector('#load-requests');
const loginMessage = document.querySelector('#admin-message');
const dashboardMessage = document.querySelector('#dashboard-message');
const requestList = document.querySelector('#request-list');
const bookingRequestList = document.querySelector('#booking-request-list');
const activeBookingList = document.querySelector('#active-booking-list');
const equipmentGrid = document.querySelector('#admin-instrument-grid');
let currentRole = '';

function setMessage(text, error = false) {
  const target = loginPanel.hidden ? dashboardMessage : loginMessage;
  target.textContent = text;
  target.classList.toggle('error', error);
}

function renderRequests(requests) {
  requestList.replaceChildren();
  if (!requests.length) {
    const empty = document.createElement('p');
    empty.className = 'catalog-message';
    empty.textContent = 'No pending account requests.';
    requestList.append(empty);
    return;
  }
  for (const request of requests) {
    const row = document.createElement('article');
    row.className = 'request-card';
    const details = document.createElement('div');
    const name = document.createElement('strong');
    name.textContent = request.name;
    const email = document.createElement('span');
    email.textContent = request.email;
    const scope = document.createElement('small');
    scope.textContent = request.requestType === 'LAB_TECHNICIAN'
      ? `Lab Technician | ${request.institution} | ${request.department}`
      : request.requestType === 'RESEARCHER_STUDENT'
        ? `Researcher / Student | ${request.institution || 'No institution assigned'}`
        : `Department Head | ${request.institution || ''} | ${request.department || ''}`;
    const date = document.createElement('small');
    date.textContent = `Requested ${request.createdAt}`;
    details.append(name, email, scope, date);
    const approve = document.createElement('button');
    approve.type = 'button';
    approve.className = 'approve-button';
    approve.textContent = 'Approve access';
    approve.addEventListener('click', async () => {
      approve.disabled = true;
      try {
      const endpoint=currentRole==='INSTITUTION_ADMIN'&&['LAB_TECHNICIAN','RESEARCHER_STUDENT'].includes(request.requestType)?`/api/admin/institution-users/${request.requestId}/approve`:currentRole==='INSTITUTION_ADMIN'?`/api/department-head-requests/${request.requestId}/approve`:`/api/admin/users/${request.id}/approve`;
      const response = await fetch(endpoint, { method: 'POST' });
        const result = await response.json();
        if (!response.ok) throw new Error(result.error || 'Could not approve account.');
        await loadDashboard(`Approved ${request.name}.`);
      } catch (error) {
        approve.disabled = false;
        setMessage(error.message, true);
      }
    });
    row.append(details, approve);
    if(currentRole==='INSTITUTION_ADMIN'){const reject=document.createElement('button');reject.type='button';reject.className='reject-button';reject.textContent='Reject request';reject.addEventListener('click',async()=>{const requestLabel=request.requestType==='LAB_TECHNICIAN'?'Lab Technician':request.requestType==='RESEARCHER_STUDENT'?'Researcher / Student':'Department Head';const reason=window.prompt(`Reason for rejecting this ${requestLabel} request:`);if(!reason?.trim())return;const endpoint=['LAB_TECHNICIAN','RESEARCHER_STUDENT'].includes(request.requestType)?`/api/admin/institution-users/${request.requestId}/reject`:`/api/department-head-requests/${request.requestId}/reject`;const response=await fetch(endpoint,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({reason:reason.trim()})});const result=await response.json().catch(()=>({}));if(!response.ok){setMessage(result.error||'Could not reject the request.',true);return;}await loadDashboard(`Rejected ${request.name}.`);});row.append(reject);}
    requestList.append(row);
  }
}

function emptyRow(text) {
  const empty = document.createElement('p');
  empty.className = 'catalog-message';
  empty.textContent = text;
  return empty;
}

function localTime(value) { return window.formatLabTime(value); }

function renderBookingApprovals(bookings) {
  bookingRequestList.replaceChildren();
  if (!bookings.length) { bookingRequestList.append(emptyRow('No pending booking approvals.')); return; }
  for (const booking of bookings) {
    const row = document.createElement('article'); row.className = 'request-card';
    const details = document.createElement('div');
    const equipment = document.createElement('strong'); equipment.textContent = booking.equipmentName;
    const student = document.createElement('span'); student.textContent = `Student: ${booking.userName} · ${booking.userEmail}`;
    const time = document.createElement('span'); time.textContent = `${localTime(booking.startTime)} – ${localTime(booking.endTime)}`;
    const purpose = document.createElement('small'); purpose.textContent = `Purpose: ${booking.purpose}`;
    details.append(equipment, student, time, purpose);
    const actions = document.createElement('div'); actions.className = 'admin-booking-actions';
    const approve = document.createElement('button'); approve.type = 'button'; approve.className = 'approve-button'; approve.textContent = 'Approve';
    approve.addEventListener('click', () => decideBooking(booking.id, 'approve', approve));
    const reject = document.createElement('button'); reject.type = 'button'; reject.className = 'reject-button'; reject.textContent = 'Reject';
    reject.addEventListener('click', () => currentRole==='INSTITUTION_ADMIN' ? decideBooking(booking.id, 'reject', reject) : decideBooking(booking.id, 'reject', reject));
    actions.append(approve, reject); row.append(details, actions); bookingRequestList.append(row);
  }
}

function renderCurrentUse(bookings) {
  activeBookingList.replaceChildren();
  if (!bookings.length) { activeBookingList.append(emptyRow(['INSTITUTION_ADMIN','LAB_MANAGER'].includes(currentRole)?'No bookings are scheduled for this institution.':'No equipment has an active booking right now.')); return; }
  for (const booking of bookings) {
    const row = document.createElement('article'); row.className = 'request-card';
    const details = document.createElement('div');
    const equipment = document.createElement('strong'); equipment.textContent = `${booking.equipmentName} · ${booking.status.replaceAll('_',' ')}`;
    const student = document.createElement('span'); student.textContent = `Student: ${booking.userName} · ${booking.userEmail}`;
    const time = document.createElement('span'); time.textContent = `${localTime(booking.startTime)} – ${localTime(booking.endTime)}`;
    const purpose = document.createElement('small'); purpose.textContent = `Purpose: ${booking.purpose}`;
    details.append(equipment, student, time, purpose); row.append(details);if(['INSTITUTION_ADMIN','LAB_MANAGER'].includes(currentRole)&&['CONFIRMED','PENDING_APPROVAL'].includes(booking.status)){const cancel=document.createElement('button');cancel.type='button';cancel.className='reject-button';cancel.textContent='Cancel booking';cancel.addEventListener('click',async()=>{const reason=window.prompt('Reason for cancelling this booking:');if(!reason?.trim())return;const response=await fetch(`/api/bookings/${booking.id}/cancel`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({reason:reason.trim()})});const result=await response.json().catch(()=>({}));if(!response.ok){setMessage(result.error||'Could not cancel booking.',true);return;}await loadDashboard('Booking cancelled.');});row.append(cancel);} activeBookingList.append(row);
  }
}

async function decideBooking(id, decision, button) {
  const reason = decision === 'reject' ? window.prompt('Reason for rejecting this booking:') : null;
  if (decision === 'reject' && !reason?.trim()) return;
  button.disabled = true;
  try {
    const response = await fetch(`/api/bookings/${id}/${decision}`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      ...(decision === 'reject' ? { body: JSON.stringify({ reason: reason.trim() }) } : {})
    });
    const result = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(result.error || `Could not ${decision} booking.`);
    await loadDashboard(decision === 'approve' ? 'Booking approved.' : 'Booking rejected.');
  } catch (error) { button.disabled = false; setMessage(error.message, true); }
}

function renderEquipment(items) {
  equipmentGrid.replaceChildren();
  document.querySelector('#admin-instrument-count').textContent = items.length;
  for (const item of items) {
    const card = document.createElement('article');
    card.className = 'instrument-card';
    const top = document.createElement('div');
    top.className = 'instrument-card-top';
    const icon = document.createElement('span');
    icon.className = 'instrument-icon';
    icon.textContent = '⚗';
    const category = document.createElement('span');
    category.className = 'instrument-category';
    category.textContent = item.category;
    const status = document.createElement('span');
    status.className = `instrument-status ${item.status.toLowerCase().replaceAll(' ', '-')}`;
    status.textContent = item.status;
    top.append(icon, category, status);
    const name = document.createElement('h2');
    name.textContent = item.name;
    const description = document.createElement('p');
    description.className = 'instrument-description';
    description.textContent = item.description;
    const location = document.createElement('div');
    location.className = 'instrument-location';
    const locationLabel = document.createElement('span');
    locationLabel.textContent = item.location;
    location.append(locationLabel);
    card.append(top, name, description, location);if(item.specifications){const specs=document.createElement('p');specs.className='instrument-description';specs.textContent=`Specifications: ${item.specifications}`;card.append(specs);}
    if(['SYSTEM_ADMIN','INSTITUTION_ADMIN','LAB_MANAGER'].includes(currentRole)){
      const actions=document.createElement('div');actions.className='admin-booking-actions';const statusSelect=document.createElement('select');for(const status of ['AVAILABLE','UNDER_MAINTENANCE','OUT_OF_SERVICE','RETIRED'])statusSelect.append(new Option(status.replaceAll('_',' '),status));statusSelect.value=item.status.toUpperCase().replaceAll(' ','_');const saveStatus=document.createElement('button');saveStatus.type='button';saveStatus.className='calendar-button';saveStatus.textContent='Update status';saveStatus.addEventListener('click',async()=>{const response=await fetch(`/api/instruments/${item.id}/status`,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({status:statusSelect.value})});const result=await response.json().catch(()=>({}));if(!response.ok){setMessage(result.error||'Could not update status.',true);return;}await loadDashboard('Equipment status updated.');});const edit=document.createElement('button');edit.type='button';edit.className='calendar-button';edit.textContent='Edit details';edit.addEventListener('click',async()=>{const newName=window.prompt('Equipment name:',item.name);if(newName===null)return;const category=window.prompt('Category:',item.category);if(category===null)return;const locationValue=window.prompt('Location:',item.location);if(locationValue===null)return;const descriptionValue=window.prompt('Description:',item.description||'');const response=await fetch(`/api/instruments/${item.id}/details`,{method:'PATCH',headers:{'Content-Type':'application/json'},body:JSON.stringify({name:newName,category,location:locationValue,description:descriptionValue})});const result=await response.json().catch(()=>({}));if(!response.ok){setMessage(result.error||'Could not update equipment.',true);return;}await loadDashboard('Equipment details updated.');});const tags=document.createElement('button');tags.type='button';tags.className='calendar-button';tags.textContent='Tags';tags.addEventListener('click',async()=>{const value=window.prompt('Enter comma-separated equipment tags:');if(value===null)return;const response=await fetch(`/api/equipment/${item.id}/tags`,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({tags:value.split(',').map(v=>v.trim()).filter(Boolean)})});const result=await response.json().catch(()=>({}));setMessage(response.ok?'Equipment tags saved.':result.error||'Could not save tags.',!response.ok);});const doc=document.createElement('button');doc.type='button';doc.className='calendar-button';doc.textContent='Add document';doc.addEventListener('click',async()=>{const title=window.prompt('Document title:');if(!title)return;const url=window.prompt('Document URL:');if(!url)return;const response=await fetch(`/api/equipment/${item.id}/documents`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({title,url,type:'OTHER'})});const result=await response.json().catch(()=>({}));setMessage(response.ok?'Equipment document saved.':result.error||'Could not save document.',!response.ok);});const calibration=document.createElement('button');calibration.type='button';calibration.className='calendar-button';calibration.textContent='Add calibration';calibration.addEventListener('click',async()=>{const calibratedAt=window.prompt('Calibration date (YYYY-MM-DD):');if(!calibratedAt)return;const dueDate=window.prompt('Next due date (YYYY-MM-DD):');if(!dueDate)return;const performedBy=window.prompt('Performed by:')||'';const response=await fetch(`/api/equipment/${item.id}/calibrations`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({calibratedAt,dueDate,performedBy})});const result=await response.json().catch(()=>({}));setMessage(response.ok?'Calibration record saved.':result.error||'Could not save calibration.',!response.ok);});actions.append(statusSelect,saveStatus,edit,tags,doc,calibration);card.append(actions);
    }
    equipmentGrid.append(card);
  }
}

async function loadDashboard(successMessage) {
  setMessage('Loading equipment and approval requests...');
  try {
    const requestPromise=currentRole==='SYSTEM_ADMIN'?fetch('/api/admin/pending'):currentRole==='INSTITUTION_ADMIN'?loadInstitutionAccessRequests():Promise.resolve({ok:true,json:async()=>[]});
    const staff=currentRole==='INSTITUTION_ADMIN'||currentRole==='LAB_MANAGER';
    const [requestsResponse, equipmentResponse, bookingsResponse, activeResponse] = await Promise.all([
      requestPromise,
      fetch('/api/instruments'),
      fetch(staff?'/api/bookings/pending-approvals':'/api/admin/bookings/pending'),
      fetch(staff?'/api/bookings/institution':'/api/admin/bookings/current-use')
    ]);
    const [requestPayload, equipment, bookings, activeBookings] = await Promise.all([
      requestsResponse.json(), equipmentResponse.json(), bookingsResponse.json(), activeResponse.json()
    ]);
    const requests=Array.isArray(requestPayload)?requestPayload:(requestPayload.items||[]);
    if (!requestsResponse.ok) throw new Error(requestPayload.error || 'Could not load pending requests.');
    if (!equipmentResponse.ok) throw new Error(equipment.error || 'Could not load equipment catalog.');
    if (!bookingsResponse.ok) throw new Error(bookings.error || 'Could not load booking approvals.');
    if (!activeResponse.ok) throw new Error(activeBookings.error || 'Could not load current equipment use.');
    renderRequests(requests);
    renderEquipment(equipment);
    renderBookingApprovals(bookings);
    document.querySelector('#active-bookings-title').textContent=staff?'Institution bookings':'Equipment in use now';
    renderCurrentUse(activeBookings);
    document.querySelector('#institution-tools').hidden=currentRole!=='INSTITUTION_ADMIN';
    document.querySelector('#equipment-tools').hidden=!['INSTITUTION_ADMIN','SYSTEM_ADMIN'].includes(currentRole);
    document.querySelector('#system-tools').hidden=currentRole!=='SYSTEM_ADMIN';
    if(currentRole==='SYSTEM_ADMIN')await loadSystemUsers();
    if(currentRole==='INSTITUTION_ADMIN')await loadInstitutionUsers();
    await loadInstitutionOptions();
    setMessage(successMessage || `${requests.length} pending access request${requests.length === 1 ? '' : 's'} · ${bookings.length} booking approval${bookings.length === 1 ? '' : 's'} · ${equipment.length} equipment items.`);
  } catch (error) { setMessage(error.message, true); }
}

async function loadInstitutionAccessRequests(){
  const responses=await Promise.all([fetch('/api/department-head-requests'),fetch('/api/admin/users')]);
  const payloads=await Promise.all(responses.map(response=>response.json().catch(()=>({}))));
  if(responses.every(response=>!response.ok))return {ok:false,json:async()=>payloads.find(payload=>payload.error)||{error:'Could not load institution account requests.'}};
  responses.forEach((response,index)=>{if(!response.ok)console.warn('An institution approval source could not be loaded.',payloads[index]);});
  const departmentHeads=(responses[0].ok?payloads[0].items||[]:[]).map(item=>({...item,requestType:'DEPARTMENT_HEAD'}));
  const pendingAccounts=(responses[1].ok?payloads[1].items||[]:[]).filter(user=>!user.approved&&user.active&&['LAB_TECHNICIAN','RESEARCHER_STUDENT'].includes(user.role)).map(user=>({...user,requestId:user.id,requestType:user.role,institution:user.institutionName,department:user.departmentName||'No department'}));
  const items=[...departmentHeads,...pendingAccounts].sort((a,b)=>String(a.createdAt||'').localeCompare(String(b.createdAt||'')));
  return {ok:true,json:async()=>({items})};
}

async function loadInstitutionOptions(){try{const response=await fetch('/api/institutions');if(!response.ok)return;const institutions=await response.json();for(const id of ['department-institution-admin','equipment-owner-admin','institution-admin-institution']){const select=document.getElementById(id);if(!select)continue;select.replaceChildren(new Option('Select institution',''));for(const institution of institutions)select.append(new Option(institution.name,institution.id));select.hidden=currentRole!=='SYSTEM_ADMIN'&&id!=='institution-admin-institution';}const depResponse=await fetch('/api/admin/departments');if(depResponse.ok){const depData=await depResponse.json(),select=document.querySelector('#equipment-department-admin');select.replaceChildren(new Option('No department',''));for(const dep of depData.items||[])select.append(new Option(`${dep.name} (${dep.code})`,dep.id));}}catch{}}
async function loadInstitutionUsers(){const host=document.querySelector('#institution-user-list');host.replaceChildren();const [usersResponse,departmentsResponse]=await Promise.all([fetch('/api/admin/users'),fetch('/api/admin/departments')]);const users=await usersResponse.json(),departmentsPayload=await departmentsResponse.json();if(!usersResponse.ok){host.append(emptyRow(users.error||'Unable to load institution users.'));return;}for(const user of users.items||[]){const row=document.createElement('article');row.className='request-card';const details=document.createElement('div');const name=document.createElement('strong');name.textContent=user.name;const email=document.createElement('span');email.textContent=`${user.email} · ${user.role.replaceAll('_',' ')}`;const status=document.createElement('small');status.textContent=`${user.approved?'APPROVED':'PENDING APPROVAL'} · ${user.active?'ACTIVE':'INACTIVE'}`;details.append(name,email,status);const role=document.createElement('select');for(const value of ['RESEARCHER_STUDENT','LAB_TECHNICIAN','DEPARTMENT_HEAD','LAB_MANAGER'])role.append(new Option(value.replaceAll('_',' '),value));role.value=user.role;const department=document.createElement('select');department.append(new Option('No department',''));for(const item of departmentsPayload.items||[])department.append(new Option(`${item.name} (${item.code})`,item.id));if(user.departmentId)department.value=String(user.departmentId);const save=document.createElement('button');save.type='button';save.className='approve-button';save.textContent='Save assignment';save.addEventListener('click',async()=>{const response=await fetch(`/api/admin/users/${user.id}/affiliation`,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({departmentId:department.value?Number(department.value):null,role:role.value})});const result=await response.json();if(!response.ok){document.querySelector('#department-message').textContent=result.error||'Could not assign the role.';return;}document.querySelector('#department-message').textContent=`Updated ${user.name}.`;await loadInstitutionUsers();});const deactivate=document.createElement('button');deactivate.type='button';deactivate.className='reject-button';deactivate.textContent=user.active?'Deactivate':'Inactive';deactivate.disabled=!user.active;deactivate.addEventListener('click',async()=>{const response=await fetch(`/api/admin/users/${user.id}/deactivate`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({reason:'User deactivated'})});if(response.ok)loadInstitutionUsers();else document.querySelector('#department-message').textContent='Could not deactivate this user.';});if(!user.approved&&user.active&&['RESEARCHER_STUDENT','LAB_TECHNICIAN'].includes(user.role)){const approve=document.createElement('button');approve.type='button';approve.className='approve-button';approve.textContent='Approve account';approve.addEventListener('click',async()=>{approve.disabled=true;const response=await fetch(`/api/admin/institution-users/${user.id}/approve`,{method:'POST'});const result=await response.json().catch(()=>({}));if(!response.ok){approve.disabled=false;document.querySelector('#department-message').textContent=result.error||'Could not approve this account.';return;}document.querySelector('#department-message').textContent=`Approved ${result.name} as ${result.role.replaceAll('_',' ')}. They can sign in now.`;await loadInstitutionUsers();});row.append(details,role,department,save,approve,deactivate);}else row.append(details,role,department,save,deactivate);host.append(row);}}
async function loadSystemUsers(){const host=document.querySelector('#system-user-list');host.replaceChildren();const [usersResponse,institutionsResponse,departmentsResponse]=await Promise.all([fetch('/api/admin/users'),fetch('/api/institutions'),fetch('/api/admin/departments')]);const users=await usersResponse.json(),institutions=await institutionsResponse.json(),departmentsPayload=await departmentsResponse.json();if(!usersResponse.ok){host.append(emptyRow(users.error||'Unable to load accounts.'));return;}for(const user of users.items||[]){const row=document.createElement('article');row.className='request-card';const details=document.createElement('div');const name=document.createElement('strong');name.textContent=user.name;const email=document.createElement('span');email.textContent=`${user.email} · ${user.role.replaceAll('_',' ')}`;const status=document.createElement('small');status.textContent=`${user.approved?'APPROVED':'PENDING APPROVAL'} · ${user.active?'ACTIVE':'INACTIVE'}`;details.append(name,email,status);const institution=document.createElement('select');institution.append(new Option('Select institution',''));for(const item of institutions)institution.append(new Option(item.name,item.id));if(user.institutionId)institution.value=String(user.institutionId);const role=document.createElement('select');for(const value of ['RESEARCHER_STUDENT','LAB_TECHNICIAN','DEPARTMENT_HEAD','LAB_MANAGER','INSTITUTION_ADMIN'])role.append(new Option(value.replaceAll('_',' '),value));role.value=user.role;const department=document.createElement('select');department.append(new Option('No department',''));for(const item of departmentsPayload.items||[])department.append(new Option(`${item.name} (${item.code})`,item.id));const save=document.createElement('button');save.type='button';save.className='approve-button';save.textContent='Save role';save.addEventListener('click',async()=>{const response=await fetch(`/api/admin/users/${user.id}/affiliation`,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({institutionId:Number(institution.value),departmentId:department.value?Number(department.value):null,role:role.value})});const result=await response.json();if(!response.ok){document.querySelector('#system-message').textContent=result.error||'Could not update the role.';return;}document.querySelector('#system-message').textContent=`Updated ${user.name}.`;await loadSystemUsers();});const deactivate=document.createElement('button');deactivate.type='button';deactivate.className='reject-button';deactivate.textContent=user.active?'Deactivate':'Inactive';deactivate.disabled=!user.active;deactivate.addEventListener('click',async()=>{const response=await fetch(`/api/admin/users/${user.id}/deactivate`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({reason:'User deactivated by System Administrator'})});if(response.ok)loadSystemUsers();else document.querySelector('#system-message').textContent='Could not deactivate this account.';});row.append(details,institution,role,department,save,deactivate);host.append(row);}}

function showAdminDashboard() {
  loginPanel.hidden = true;
  adminContent.hidden = false;
  logoutButton.hidden = false;
  loadDashboard();
}

loginButton.addEventListener('click', async () => {
  setMessage('Signing in...');
  try {
    const response = await fetch('/api/admin/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: emailInput.value, password: passwordInput.value })
    });
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || 'Admin sign-in failed.');
    passwordInput.value = '';
    showAdminDashboard();
    window.dispatchEvent(new Event('labresource:session-changed'));
  } catch (error) { setMessage(error.message, true); }
});

passwordInput.addEventListener('keydown', event => { if (event.key === 'Enter') loginButton.click(); });
emailInput.addEventListener('keydown', event => { if (event.key === 'Enter') passwordInput.focus(); });
loadButton.addEventListener('click', () => loadDashboard());
logoutButton.addEventListener('click', async () => {
  await fetch('/api/admin/logout', { method: 'POST' });
  window.dispatchEvent(new Event('labresource:session-changed'));
  requestList.replaceChildren();
  bookingRequestList.replaceChildren();
  activeBookingList.replaceChildren();
  equipmentGrid.replaceChildren();
  adminContent.hidden = true;
  loginPanel.hidden = false;
  logoutButton.hidden = true;
  setMessage('Signed out.');
});

fetch('/api/auth/me').then(async response=>{if(!response.ok)return;const data=await response.json();if(['INSTITUTION_ADMIN','LAB_MANAGER'].includes(data.user.role)){currentRole=data.user.role;showAdminDashboard();}}).catch(()=>{});
fetch('/api/admin/session').then(response => { if (response.ok) {currentRole='SYSTEM_ADMIN';showAdminDashboard();} }).catch(() => {});

document.querySelector('#institution-form').addEventListener('submit',async event=>{event.preventDefault();const name=document.querySelector('#institution-name-admin').value.trim();const response=await fetch('/api/admin/institutions',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({name})});const result=await response.json();document.querySelector('#system-message').textContent=response.ok?`Added ${name}.`:result.error||'Could not create institution.';if(response.ok){event.target.reset();loadInstitutionOptions();}});
document.querySelector('#institution-admin-form').addEventListener('submit',async event=>{event.preventDefault();const message=document.querySelector('#institution-admin-message');message.textContent='Creating account...';const body={name:document.querySelector('#institution-admin-name').value.trim(),email:document.querySelector('#institution-admin-email').value.trim(),password:document.querySelector('#institution-admin-password').value,institutionId:Number(document.querySelector('#institution-admin-institution').value)};try{const response=await fetch('/api/admin/institution-admins',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const result=await response.json().catch(()=>({}));if(!response.ok)throw new Error(result.error||'Could not create the account.');event.target.reset();message.textContent=`Institution Administrator account created for ${result.user.email}. They can now sign in using this Gmail/email and the initial password.`;await loadSystemUsers();}catch(error){message.textContent=error.message;}});
document.querySelector('#department-form').addEventListener('submit',async event=>{event.preventDefault();const body={name:document.querySelector('#department-name-admin').value.trim(),code:document.querySelector('#department-code-admin').value.trim()};if(currentRole==='SYSTEM_ADMIN')body.institutionId=Number(document.querySelector('#department-institution-admin').value);const response=await fetch('/api/admin/departments',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const result=await response.json();document.querySelector('#department-message').textContent=response.ok?'Department created.':result.error||'Could not create department.';if(response.ok)event.target.reset();});
document.querySelector('#equipment-form').addEventListener('submit',async event=>{event.preventDefault();const department=document.querySelector('#equipment-department-admin').value;const body={name:document.querySelector('#equipment-name-admin').value.trim(),category:document.querySelector('#equipment-category-admin').value.trim(),location:document.querySelector('#equipment-location-admin').value.trim(),assetTag:document.querySelector('#equipment-tag-admin').value.trim()||null,description:document.querySelector('#equipment-description-admin').value.trim(),specifications:document.querySelector('#equipment-specifications-admin').value.trim(),manufacturer:document.querySelector('#equipment-manufacturer-admin').value.trim(),model:document.querySelector('#equipment-model-admin').value.trim(),serialNumber:document.querySelector('#equipment-serial-admin').value.trim(),hourlyCost:Number(document.querySelector('#equipment-cost-admin').value||0),purchaseDate:document.querySelector('#equipment-purchase-date-admin').value||null,purchaseCost:document.querySelector('#equipment-purchase-cost-admin').value?Number(document.querySelector('#equipment-purchase-cost-admin').value):null,departmentId:department?Number(department):null,shareable:document.querySelector('#equipment-shareable-admin').checked,requiresApproval:document.querySelector('#equipment-approval-admin').checked};if(currentRole==='SYSTEM_ADMIN')body.ownerInstitutionId=Number(document.querySelector('#equipment-owner-admin').value);const response=await fetch('/api/instruments',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const result=await response.json();document.querySelector('#equipment-message').textContent=response.ok?'Equipment added.':result.error||'Could not add equipment.';if(response.ok){event.target.reset();await loadDashboard();}});
