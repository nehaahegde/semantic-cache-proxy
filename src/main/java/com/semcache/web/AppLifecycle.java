package com.semcache.web;

import com.semcache.config.CacheConfig;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

@WebListener
public class AppLifecycle implements ServletContextListener {
    @Override public void contextInitialized(ServletContextEvent e) {
        e.getServletContext().setAttribute(AppContext.KEY, new AppContext(new CacheConfig()));
    }

    @Override public void contextDestroyed(ServletContextEvent e) {
        Object o = e.getServletContext().getAttribute(AppContext.KEY);
        if (o instanceof AppContext a) a.close();
    }
}
