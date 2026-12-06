const institutionLoginForm=document.querySelector('#institution-admin-login-form');
const institutionLoginMessage=document.querySelector('#institution-admin-login-message');
institutionLoginForm.addEventListener('submit',async event=>{
  event.preventDefault();
  const button=institutionLoginForm.querySelector('button[type="submit"]');
  button.disabled=true;
  institutionLoginMessage.textContent='Checking Institution Administrator account...';
  institutionLoginMessage.classList.remove('error');
  try{
    const response=await fetch('/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:document.querySelector('#institution-admin-login-email').value.trim(),password:document.querySelector('#institution-admin-login-password').value})});
    const result=await response.json().catch(()=>({}));
    if(!response.ok)throw new Error(result.error||'Sign in failed. Check your email and password.');
    if(result.user?.role!=='INSTITUTION_ADMIN'){
      await fetch('/api/auth/logout',{method:'POST'});
      throw new Error('This sign-in is for Institution Administrator accounts. Use the regular sign-in page for other roles.');
    }
    window.location.assign('/workspace.html#%2Faccess-center.html');
  }catch(error){institutionLoginMessage.textContent=error.message||'Could not sign in. Please try again.';institutionLoginMessage.classList.add('error');}
  finally{button.disabled=false;}
});
