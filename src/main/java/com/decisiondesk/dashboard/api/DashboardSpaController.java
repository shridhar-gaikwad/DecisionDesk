package com.decisiondesk.dashboard.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * SPA fallback (P8): a direct navigation or refresh on one of the dashboard's client-side routes is a GET for
 * a path with no matching static file, so Spring would 404 it. Forward each one to the built index.html instead
 * and let React Router take over. Keep this list in sync with DecisionDesk_FE's App.jsx routes.
 */
@Controller
public class DashboardSpaController {

    @GetMapping({"/login", "/register", "/documents", "/assistant", "/usage"})
    public String index() {
        return "forward:/index.html";
    }
}
