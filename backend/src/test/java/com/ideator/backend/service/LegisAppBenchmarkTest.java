package com.ideator.backend.service;

import com.fasterxml.jackson.databind.*;
import com.ideator.backend.domain.Project;
import com.ideator.backend.exception.ApiException;
import com.ideator.backend.repository.*;
import com.ideator.backend.security.UserPrincipal;
import com.ideator.backend.web.PhaseController;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class LegisAppBenchmarkTest {
    @Autowired PhaseController phases;
    @Autowired MarkdownGeneratorService markdown;
    @Autowired UserRepository users;
    @Autowired ProjectRepository projects;
    @Autowired ObjectMapper json;

    @AfterEach void logout() { SecurityContextHolder.clearContext(); }

    @Test void editedHealthProjectRequiresNewApprovalsAndExportsSavedArtifacts() throws Exception {
        var user = users.findByEmailIgnoreCase("demo@ideator.com").orElseThrow();
        var principal = UserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,principal.getAuthorities()));
        var p = new Project();
        p.setOwner(user);
        p.setName("Salud Familiar");
        UUID id = projects.save(p).getId();
        assertThrows(ApiException.class,() -> markdown.render(id,true));
        var rf = json.createArrayNode();
        var tables = json.createArrayNode();
        var endpoints = json.createArrayNode();
        var screens = json.createArrayNode();
        for (int n=1;n<=6;n++) {
            String code = "RF0" + n;
            rf.add(code);
            for (int t=0;t<3;t++) tables.addObject().put("name","entidad_" + n + "_" + t).putArray("requirementIds").add(code);
            endpoints.addObject().put("path","/salud/" + n).put("httpMethod","GET").putArray("requirementIds").add(code);
            screens.addObject().put("name","Vista " + n).put("wireframeHtml","<main>Salud</main>").putArray("requirementIds").add(code);
        }
        var a = json.createObjectNode().put("statement","Salud Familiar");
        a.set("requirements",rf);
        phases.save(id,"context",a);
        phases.save(id,"db-spec",json.createObjectNode().set("tables",tables));
        phases.save(id,"api-spec",endpoints);
        phases.save(id,"ui-map",json.createObjectNode().set("screens",screens));
        for (String path : List.of("security-spec","qa-spec","architecture","finops-spec"))
            phases.save(id,path,json.createObjectNode().put("description","Revisado para Salud Familiar"));
        for (String letter : "abcdefgh".split("")) phases.approve(id,letter);
        assertTrue(markdown.render(id,true).contains("entidad_6_2"));
        assertTrue(markdown.render(id,true).contains("100%"));
        assertTrue(markdown.render(id,false).contains("5434"));
        phases.save(id,"context",a.put("statement","Revisión familiar"));
        assertEquals("OUTDATED",((Map<?,?>) phases.status(id).get("states")).get("FINOPS"));
        assertThrows(ApiException.class,() -> markdown.render(id,false));
        for (String letter : "abcdefgh".split("")) phases.approve(id,letter);
        assertTrue(markdown.render(id,true).contains("Revisión familiar"));
    }
}
