package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.entity.*;
import tn.attijari.workflowback.repository.*;

import java.util.List;

@RestController
@RequestMapping("/api/referentiel")
@RequiredArgsConstructor
public class ReferentielController {

    private final AgenceRepository     agenceRepository;
    private final MarcheRepository     marcheRepository;
    private final OperationRepository  operationRepository;
    private final SpecialiteRepository specialiteRepository;
    private final ProduitRepository    produitRepository;
    private final SegmentRepository    segmentRepository;
    private final TableRepository      tableRepository;
    private final AttributRepository   attributRepository;

    @GetMapping("/agences")     public List<Agence>     agences()     { return agenceRepository.findAll(); }
    @GetMapping("/marches")     public List<Marche>     marches()     { return marcheRepository.findAll(); }
    @GetMapping("/operations")  public List<Operation>  operations()  { return operationRepository.findAll(); }
    @GetMapping("/specialites") public List<Specialite> specialites() { return specialiteRepository.findAll(); }
    @GetMapping("/produits")    public List<Produit>    produits()    { return produitRepository.findAll(); }
    @GetMapping("/segments")    public List<Segment>    segments()    { return segmentRepository.findAll(); }
    @GetMapping("/tables")      public List<Table>      tables()      { return tableRepository.findAll(); }

    @GetMapping("/agences/{id}")     public Agence     agence(    @PathVariable Long id) { return agenceRepository.findById(id).orElseThrow(); }
    @GetMapping("/marches/{id}")     public Marche     marche(    @PathVariable Long id) { return marcheRepository.findById(id).orElseThrow(); }
    @GetMapping("/operations/{id}")  public Operation  operation( @PathVariable Long id) { return operationRepository.findById(id).orElseThrow(); }
    @GetMapping("/specialites/{id}") public Specialite specialite(@PathVariable Long id) { return specialiteRepository.findById(id).orElseThrow(); }
    @GetMapping("/produits/{id}")    public Produit    produit(   @PathVariable Long id) { return produitRepository.findById(id).orElseThrow(); }
    @GetMapping("/segments/{id}")    public Segment    segment(   @PathVariable Long id) { return segmentRepository.findById(id).orElseThrow(); }
    @GetMapping("/tables/{id}")      public Table      table(     @PathVariable Long id) { return tableRepository.findById(id).orElseThrow(); }

    @GetMapping("/attribut-types")
    public List<String> attributTypes() { return attributRepository.findDistinctTypes(); }
}
