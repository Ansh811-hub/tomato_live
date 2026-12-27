package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.entity.MenuItem;
import com.tomato.tomato_live.entity.Restaurant;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.repository.MenuItemRepository;
import com.tomato.tomato_live.repository.RestaurantRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/restaurants")
public class RestaurantCatalogController {

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantCatalogController(
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<RestaurantDto> listRestaurants() {
        return restaurantRepository.findByOpenTrueOrderByNameAsc().stream()
                .map(RestaurantCatalogController::toDto)
                .toList();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public RestaurantDto getRestaurant(@PathVariable UUID id) {
        Restaurant restaurant = restaurantRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found"));
        return toDto(restaurant);
    }

    @GetMapping("/{id}/menu")
    @Transactional(readOnly = true)
    public List<MenuItemDto> getMenu(@PathVariable UUID id) {
        if (!restaurantRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found");
        }
        return menuItemRepository.findByRestaurantIdAndAvailableTrueOrderByCategoryAscNameAsc(id).stream()
                .map(RestaurantCatalogController::toMenuDto)
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RestaurantDto createRestaurant(
            @Valid @RequestBody CreateRestaurantRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        AuthenticatedUser actor = AuthenticatedUser.fromJwt(jwt);
        if (actor.role() != Role.RESTAURANT && actor.role() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only restaurants or admins can create listings");
        }
        UUID id = request.id() != null ? request.id() : UUID.randomUUID();
        Restaurant restaurant = new Restaurant(
                id,
                actor.id(),
                request.name().trim(),
                request.cuisine().trim(),
                request.description() != null ? request.description().trim() : null,
                request.address().trim(),
                request.latitude(),
                request.longitude(),
                true
        );
        return toDto(restaurantRepository.saveAndFlush(restaurant));
    }

    @PostMapping("/{id}/menu")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public MenuItemDto addMenuItem(
            @PathVariable UUID id,
            @Valid @RequestBody CreateMenuItemRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        AuthenticatedUser actor = AuthenticatedUser.fromJwt(jwt);
        Restaurant restaurant = restaurantRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found"));

        boolean allowed = actor.role() == Role.ADMIN
                || (actor.role() == Role.RESTAURANT
                && restaurant.getOwnerUserId() != null
                && restaurant.getOwnerUserId().equals(actor.id()));
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to edit this menu");
        }

        MenuItem item = new MenuItem(
                UUID.randomUUID(),
                restaurant.getId(),
                request.name().trim(),
                request.description() != null ? request.description().trim() : null,
                request.category().trim(),
                request.price(),
                true
        );
        return toMenuDto(menuItemRepository.saveAndFlush(item));
    }

    private static RestaurantDto toDto(Restaurant r) {
        return new RestaurantDto(
                r.getId(), r.getOwnerUserId(), r.getName(), r.getCuisine(),
                r.getDescription(), r.getAddress(), r.getLatitude(), r.getLongitude(),
                r.isOpen(), r.getCreatedAt()
        );
    }

    private static MenuItemDto toMenuDto(MenuItem m) {
        return new MenuItemDto(
                m.getId(), m.getRestaurantId(), m.getName(), m.getDescription(),
                m.getCategory(), m.getPrice(), m.isAvailable(), m.getCreatedAt()
        );
    }

    public record RestaurantDto(
            UUID id,
            UUID ownerUserId,
            String name,
            String cuisine,
            String description,
            String address,
            double latitude,
            double longitude,
            boolean open,
            Instant createdAt
    ) {
    }

    public record MenuItemDto(
            UUID id,
            UUID restaurantId,
            String name,
            String description,
            String category,
            BigDecimal price,
            boolean available,
            Instant createdAt
    ) {
    }

    public record CreateRestaurantRequest(
            UUID id,
            @NotBlank @Size(max = 160) String name,
            @NotBlank @Size(max = 100) String cuisine,
            @Size(max = 500) String description,
            @NotBlank @Size(max = 300) String address,
            @DecimalMin("-90.0") @DecimalMax("90.0") double latitude,
            @DecimalMin("-180.0") @DecimalMax("180.0") double longitude
    ) {
    }

    public record CreateMenuItemRequest(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 500) String description,
            @NotBlank @Size(max = 80) String category,
            @NotNull @DecimalMin("0.01") BigDecimal price
    ) {
    }
}
