package app.textbuddy.web.advisor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class AdvisorCatalogControllerMvcTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Test
    void getAdvisorDocsReturnsStaticCatalog() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();

        mockMvc.perform(get("/api/advisor/docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].name").value("empfehlungen-anglizismen-maerz-2020"))
                .andExpect(jsonPath("$[0].title").value("Empfehlungen zu Anglizismen"))
                .andExpect(jsonPath("$[0].documentUrl").value("/api/advisor/doc/empfehlungen-anglizismen-maerz-2020"))
                .andExpect(jsonPath("$[0].ruleCount").value(2))
                .andExpect(jsonPath("$[3].name").value("schreibweisungen"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"schreibweisungen", "Genderleitfaden", "Richtl-Gesetzestechn-A5-Stand-Januar_2019"})
    void getAdvisorDocumentReturnsPdfInline(String name) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();

        mockMvc.perform(get("/api/advisor/doc/{name}", name))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PDF))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(name + ".pdf")))
                .andExpect(content().bytes(webApplicationContext.getResource(
                        "classpath:advisor/docs/" + name + ".pdf").getContentAsByteArray()));
    }
}
