package no.unit.nva.useraccessservice.model;

import java.util.List;

@FunctionalInterface
public interface RoleSource {
  List<RoleDto> roles();
}
