package com.example.planningpoker.controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    // Eigene, konfliktfreie Landingpage (optional)
    // Die Startseite "/" liegt im GameController.landingPage()
    @GetMapping("/home")
    public String home() {
        return "index";
    }

    @GetMapping("/about")
    public String about(Model model) { return info(model, "about"); }

    @GetMapping("/faq")
    public String faq(Model model) { return info(model, "faq"); }

    @GetMapping("/imprint")
    public String imprint(Model model) { return info(model, "imprint"); }

    @GetMapping("/privacy")
    public String privacy(Model model) { return info(model, "privacy"); }

    /** All information pages share one template; {@code page} selects the text and the metadata. */
    private static String info(Model model, String page) {
        model.addAttribute("page", page);
        return "info";
    }
}
