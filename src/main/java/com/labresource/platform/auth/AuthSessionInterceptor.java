package com.labresource.platform.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

@Component
public class AuthSessionInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    private final UserRepository users;
    private static final Set<String> PUBLIC=Set.of("/api/auth/login","/api/auth/register","/api/auth/logout","/api/admin/login","/api/admin/logout","/api/admin/session","/api/institutions");
    public AuthSessionInterceptor(UserRepository users){this.users=users;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/**");}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler)throws Exception{
        String path=request.getRequestURI();if(PUBLIC.contains(path)||path.matches("/api/institutions/\\d+/departments")||("POST".equals(request.getMethod())&&"/api/department-head-requests".equals(path)))return true;
        var session=request.getSession(false);if(session==null){response.setStatus(401);return false;}
        Object value=session.getAttribute("authenticatedUser");
        if(value instanceof User old){var refreshed=users.findActiveById(old.id());if(refreshed.isPresent()){session.setAttribute("authenticatedUser",refreshed.get());return true;}session.removeAttribute("authenticatedUser");}
        if(Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin")))return true;
        response.setStatus(401);response.setContentType("application/json");response.getWriter().write("{\"error\":\"Sign in with an active account.\"}");return false;
    }
}
