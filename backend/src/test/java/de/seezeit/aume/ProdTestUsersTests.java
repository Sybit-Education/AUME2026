package de.seezeit.aume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import de.seezeit.aume.auth.DevAuthController;
import de.seezeit.aume.residence.FlatRepository;
import de.seezeit.aume.residence.ResidenceRepository;
import de.seezeit.aume.user.RoleRepository;
import de.seezeit.aume.user.StudentEntity;
import de.seezeit.aume.user.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:aume-prod-users;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "S3_ACCESS_KEY=test-backend", "S3_SECRET_KEY=test-secret-password"
})
@AutoConfigureMockMvc
@ActiveProfiles("prod")
@Transactional
class ProdTestUsersTests {
    private static final String ISSUER = "https://issuer.example.org/tenant";
    private static final String AUDIENCE = "alternate-api";
    private static final AtomicInteger JWKS_REQUESTS = new AtomicInteger();
    private static RSAKey key;
    private static HttpServer jwks;

    @DynamicPropertySource
    static void alternateProvider(DynamicPropertyRegistry properties) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test-key").generate();
        byte[] publicKeys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/keys", request -> {
            JWKS_REQUESTS.incrementAndGet();
            try (request) {
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, publicKeys.length);
                request.getResponseBody().write(publicKeys);
            }
        });
        jwks.start();
        properties.add("OIDC_ISSUER_URI", () -> ISSUER);
        properties.add("OIDC_AUDIENCE", () -> AUDIENCE);
        properties.add("OIDC_JWK_SET_URI", () -> "http://127.0.0.1:" + jwks.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void stopJwks() {
        if (jwks != null) jwks.stop(0);
    }

    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private ResidenceRepository residences;
    @Autowired private FlatRepository flats;
    @Autowired private ApplicationContext context;

    @Test
    void prodLoadsTheSampleDataWithoutDevLogin() throws Exception {
        assertThat(context.getBeansOfType(SampleData.class)).isNotEmpty();
        assertThat(context.getBeansOfType(DevAuthController.class)).isEmpty();
        assertThat(users.findByUserKey("student2")).isPresent();
        assertThat(users.findByUserKey("student3")).isPresent();
        assertThat(users.findByUserKey("caretaker").orElseThrow().getIdentitySubject())
            .isEqualTo("00000000-0000-4000-8000-000000000003");
        assertThat(residences.findFirstByName("Egg")).isEmpty();
        var europahaus = residences.findFirstByName("Europahaus").orElseThrow();
        var petershauser = residences.findFirstByName("Petershauser Straße").orElseThrow();
        assertThat(flats.findByResidenceIdAndLabel(europahaus.getId(), "E-12")).isPresent();
        assertThat(flats.findByResidenceIdAndLabel(petershauser.getId(), "P-01")).isPresent();
        assertThat(residences.findAll()).extracting(residence -> residence.getName())
            .containsAll(ResidenceMasterData.NAMES);
        assertThat(users.findByUserKey("student2").orElseThrow().getIdentitySubject())
            .isEqualTo("00000000-0000-4000-8000-000000000005");
        assertThat(users.findByUserKey("student3").orElseThrow().getIdentitySubject())
            .isEqualTo("00000000-0000-4000-8000-000000000006");
        assertThat(users.findByUserKey("clerk2").orElseThrow().getIdentitySubject())
            .isEqualTo("00000000-0000-4000-8000-000000000007");
        assertThat(users.findByUserKey("caretaker2").orElseThrow().getIdentitySubject())
            .isEqualTo("00000000-0000-4000-8000-000000000004");
        assertThat(users.findByUserKey("caretaker2").orElseThrow().getIdentityIssuer()).isNotEqualTo(ISSUER);
        mvc.perform(get("/api/auth/config")).andExpect(status().isOk())
            .andExpect(jsonPath("$.mode").value("keycloak"));
        mvc.perform(post("/api/auth/dev-login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"userKey\":\"student\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsAnotherIssuerThroughConfiguredJwksAndKeepsIdentityScopes() throws Exception {
        var residence = residences.findFirstByName("Sonnenbühl West I").orElseThrow();
        var user = new StudentEntity("external-student", "External student",
            Set.of(roles.findByName("STUDENT").orElseThrow()), residence);
        user.linkIdentity(ISSUER, "external-subject");
        users.saveAndFlush(user);

        mvc.perform(get("/api/me").header("Authorization", bearer(ISSUER, AUDIENCE, "external-subject")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.userKey").value("external-student"))
            .andExpect(jsonPath("$.roles[0]").value("STUDENT"));
        assertThat(JWKS_REQUESTS.get()).isPositive();
        mvc.perform(get("/api/me").header("Authorization", bearer(ISSUER, "another-api", "external-subject")))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", bearer("https://wrong.example.org", AUDIENCE, "external-subject")))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", bearer(ISSUER, AUDIENCE, "00000000-0000-4000-8000-000000000004")))
            .andExpect(status().isUnauthorized());
    }

    private static String bearer(String issuer, String audience, String subject) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(subject)
            .expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        token.sign(new RSASSASigner(key));
        return "Bearer " + token.serialize();
    }
}
