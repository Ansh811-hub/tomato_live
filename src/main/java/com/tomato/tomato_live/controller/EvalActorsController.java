package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.EvalActorsRequest;
import com.tomato.tomato_live.dto.EvalActorsResponse;
import com.tomato.tomato_live.dto.EvalActorsResponse.EvalActor;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.repository.UserRepository;
import com.tomato.tomato_live.security.JwtService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Evaluator actor-seeding endpoint. Disabled by default and never registered as a bean
 * unless EVAL_ACTORS_ENABLED=true (eval.actors.enabled=true).
 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "eval.actors.enabled", havingValue = "true")
@RequestMapping("/api/eval")
public class EvalActorsController {

    private final UserRepository userRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final RiderLocationStore riderLocationStore;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public EvalActorsController(
            UserRepository userRepository,
            RiderProfileRepository riderProfileRepository,
            RiderLocationStore riderLocationStore,
            PasswordEncoder passwordEncoder,
            JwtService jwtService) {
        this.userRepository = userRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.riderLocationStore = riderLocationStore;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @PostMapping("/actors")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public EvalActorsResponse createActors(@Valid @RequestBody EvalActorsRequest request) {
        String batch = UUID.randomUUID().toString().substring(0, 8);
        String randomPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        double baseLat = request.getNear() != null ? request.getNear().getLatitude() : 28.6279;
        double baseLng = request.getNear() != null ? request.getNear().getLongitude() : 77.3649;

        List<EvalActor> riders = new ArrayList<>();
        for (int i = 0; i < request.getRiders(); i++) {
            User user = createUser(
                    "eval-rider-" + batch + "-" + i + "@tomato.eval",
                    "Eval Rider " + i,
                    Role.RIDER,
                    randomPasswordHash
            );
            RiderProfile profile = new RiderProfile(user.getId(), request.getRiderCapacity());
            riderProfileRepository.saveAndFlush(profile);

            // Spread riders deterministically within ~1.5 km around the requested coordinates.
            double angle = (2.0 * Math.PI * i) / Math.max(1, request.getRiders());
            double radiusDeg = 0.002 + ((i % 5) * 0.002);
            double lat = clampLat(baseLat + radiusDeg * Math.sin(angle));
            double lng = clampLng(baseLng + radiusDeg * Math.cos(angle));
            riderLocationStore.updateLocation(user.getId(), lat, lng, true);

            String token = jwtService.generateToken(user);
            riders.add(new EvalActor(user.getId(), user.getEmail(), Role.RIDER.name(), token,
                    request.getRiderCapacity(), lat, lng));
        }

        List<EvalActor> restaurants = new ArrayList<>();
        for (int i = 0; i < request.getRestaurants(); i++) {
            User user = createUser(
                    "eval-restaurant-" + batch + "-" + i + "@tomato.eval",
                    "Eval Restaurant " + i,
                    Role.RESTAURANT,
                    randomPasswordHash
            );
            String token = jwtService.generateToken(user);
            restaurants.add(new EvalActor(user.getId(), user.getEmail(), Role.RESTAURANT.name(), token,
                    null, baseLat, baseLng));
        }

        List<EvalActor> customers = new ArrayList<>();
        for (int i = 0; i < request.getCustomers(); i++) {
            User user = createUser(
                    "eval-customer-" + batch + "-" + i + "@tomato.eval",
                    "Eval Customer " + i,
                    Role.CUSTOMER,
                    randomPasswordHash
            );
            String token = jwtService.generateToken(user);
            customers.add(new EvalActor(user.getId(), user.getEmail(), Role.CUSTOMER.name(), token,
                    null, null, null));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }

    private User createUser(String email, String fullName, Role role, String passwordHash) {
        User user = new User(email, passwordHash, fullName, role);
        return userRepository.saveAndFlush(user);
    }

    private static double clampLat(double lat) {
        return Math.max(-85.0, Math.min(85.0, lat));
    }

    private static double clampLng(double lng) {
        return Math.max(-180.0, Math.min(180.0, lng));
    }
}
