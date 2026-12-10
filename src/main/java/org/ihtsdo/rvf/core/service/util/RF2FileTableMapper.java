package org.ihtsdo.rvf.core.service.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public class RF2FileTableMapper {

	// The release package type tag that the current file naming convention adds directly after the content type,
	// e.g. sct2_ConceptEdition_Delta_INT_20270131.txt; names in the legacy convention have none.
	// The current convention also renames two refset files, which match both their names below:
	// AssociationReference -> Association and SimpleRefset -> Simple.
	private static final String PACKAGE_TYPE_TAG = "(?:Edition|Extension|Derivative)?";
	// The start of the names of the refset files with one additional concept column (cRefset), e.g. Language
	private static final String C_REFSET_FILE_PREFIX = "der2_cRefset" + PACKAGE_TYPE_TAG + "_";

	private static final String TEXT_DEFINITION_FILE_HEADER = "sct2_TextDefinition" + PACKAGE_TYPE_TAG + "_";
	private static final String STATED_RELATIONSHIP_FILE_HEADER = "sct2_StatedRelationship" + PACKAGE_TYPE_TAG + "_";
	private static final String SIMPLE_FILE_HEADER = "der2_Refset" + PACKAGE_TYPE_TAG + "_.*Simple(?:Refset)?";
	private static final String SIMPLE_MAP_FILE_HEADER = "der2_.*Refset" + PACKAGE_TYPE_TAG + "_.*SimpleMap";
	private static final String RELATIONSHIP_FILE_HEADER = "sct2_Relationship" + PACKAGE_TYPE_TAG + "_";
	private static final String RELATIONSHIP_CONCRETE_VALUES_FILE_HEADER = "sct2_RelationshipConcreteValues" + PACKAGE_TYPE_TAG + "_";
	private static final String LANGUAGE_FILE_HEADER = C_REFSET_FILE_PREFIX + ".*Language";
	private static final String COMPLEX_MAP_FILE_HEADER = "der2_iissscRefset" + PACKAGE_TYPE_TAG + "_.*ComplexMap";
	private static final String EXTENDED_MAP_FILE_HEADER = "der2_iisssccRefset" + PACKAGE_TYPE_TAG + "_.*ExtendedMap";
	private static final String ATTRIBUTE_VALUE_FILE_HEADER = C_REFSET_FILE_PREFIX + ".*AttributeValue";
	private static final String ASSOCIATION_REFERENCE_FILE_HEADER = C_REFSET_FILE_PREFIX + ".*Association(?:Reference)?";
	private static final String DESCRIPTION_FILE_HEADER = "sct2_Description" + PACKAGE_TYPE_TAG + "_";
	private static final String CONCEPT_FILE_HEADER = "sct2_Concept" + PACKAGE_TYPE_TAG + "_";
	private static final String EXPRESSION_ASSOCIATION_FILE_HEADER = "der2_sscccRefset" + PACKAGE_TYPE_TAG + "_.*ExpressionAssociation";
	private static final String MAP_CORRELATION_ORIGIN_FILE_HEADER = "der2_scccRefset" + PACKAGE_TYPE_TAG + "_.*MapCorrelationOrigin";
	private static final String MODULE_DEPENDENCY_FILE_HEADER = "der2_ssRefset" + PACKAGE_TYPE_TAG + "_.*ModuleDependency";
	private static final String REFSET_DESCRIPTOR_FILE_HEADER = "der2_cciRefset" + PACKAGE_TYPE_TAG + "_.*RefsetDescriptor";
	private static final String OWL_EXPRESSION_FILE_HEADER = "sct2_sRefset" + PACKAGE_TYPE_TAG + "_.*OWLExpression";
	private static final String MRCM_ATTRIBUTE_DOMAIN_FILE_HEADER = "der2_cissccRefset" + PACKAGE_TYPE_TAG + "_.*MRCMAttributeDomain";
	private static final String MRCM_MODULE_SCOPE_FILE_HEADER = C_REFSET_FILE_PREFIX + ".*MRCMModuleScope";
	private static final String MRCM_ATRRIBUTE_RANGE_FILE_HEADER = "der2_ssccRefset" + PACKAGE_TYPE_TAG + "_.*MRCMAttributeRange";
	private static final String MRCM_DOMAIN_FILE_HEADER = "der2_sssssssRefset" + PACKAGE_TYPE_TAG + "_.*MRCMDomain";
	private static final String DESCRIPTION_TYPE_FILE_HEADER = "der2_ciRefset" + PACKAGE_TYPE_TAG + "_.*DescriptionType";
	private static final String ATTRIBUTE_VALUE_MAP_FILE_HEADER = "der2_csRefset" + PACKAGE_TYPE_TAG + "_.*AttributeValueMap";
	private static final String EXTENDED_ASSOCIATION_FILE_HEADER = "der2_ccRefset" + PACKAGE_TYPE_TAG + "_.*ExtendedAssociation";
	private static final String IDENTIFIER_FILE_HEADER = "sct2_Identifier" + PACKAGE_TYPE_TAG + "_";
	private static final String COMPONENT_ANNOTATION_FILE_HEADER = "der2_scsRefset" + PACKAGE_TYPE_TAG + "_.*ComponentAnnotationStringValue";
	private static final String MEMBER_ANNOTATION_FILE_HEADER = "der2_sscsRefset" + PACKAGE_TYPE_TAG + "_.*MemberAnnotationStringValue";

	private static final Map<String,String> tableNameMap = new LinkedHashMap<>();
	private static final String DELTA = ".*Delta.*_*_\\d{8}.txt";
	private static final String SNAPSHOT = ".*Snapshot.*_*_\\d{8}.txt";
	private static final String FULL = ".*Full.*_*_\\d{8}.txt";
	// list of file name regex expressions with RVF table names
	static {
		// Delta
		tableNameMap.put(CONCEPT_FILE_HEADER + DELTA, "concept_d");
		tableNameMap.put(DESCRIPTION_FILE_HEADER + DELTA, "description_d");
		tableNameMap.put(ASSOCIATION_REFERENCE_FILE_HEADER+ DELTA, "associationrefset_d");
		tableNameMap.put(ATTRIBUTE_VALUE_FILE_HEADER + DELTA, "attributevaluerefset_d");
		tableNameMap.put(COMPLEX_MAP_FILE_HEADER + DELTA, "complexmaprefset_d");
		tableNameMap.put(EXTENDED_MAP_FILE_HEADER + DELTA, "extendedmaprefset_d");
		tableNameMap.put(LANGUAGE_FILE_HEADER + DELTA, "langrefset_d");
		tableNameMap.put(RELATIONSHIP_FILE_HEADER + DELTA, "relationship_d");
		tableNameMap.put(RELATIONSHIP_CONCRETE_VALUES_FILE_HEADER + DELTA, "relationship_concrete_values_d");
		tableNameMap.put(SIMPLE_MAP_FILE_HEADER + DELTA, "simplemaprefset_d");
		tableNameMap.put(SIMPLE_FILE_HEADER + DELTA, "simplerefset_d");
		tableNameMap.put(STATED_RELATIONSHIP_FILE_HEADER + DELTA, "stated_relationship_d");
		tableNameMap.put(TEXT_DEFINITION_FILE_HEADER + DELTA, "textdefinition_d");
		tableNameMap.put(EXPRESSION_ASSOCIATION_FILE_HEADER + DELTA, "expressionassociationrefset_d");
		tableNameMap.put(MAP_CORRELATION_ORIGIN_FILE_HEADER + DELTA, "mapcorrelationoriginrefset_d");
		tableNameMap.put(MODULE_DEPENDENCY_FILE_HEADER + DELTA, "moduledependencyrefset_d");
		tableNameMap.put(REFSET_DESCRIPTOR_FILE_HEADER + DELTA, "refsetdescriptor_d");
		tableNameMap.put(OWL_EXPRESSION_FILE_HEADER + DELTA, "owlexpressionrefset_d");
		tableNameMap.put(MRCM_ATTRIBUTE_DOMAIN_FILE_HEADER + DELTA, "mrcmattributedomainrefset_d");
		tableNameMap.put(MRCM_MODULE_SCOPE_FILE_HEADER + DELTA, "mrcmmodulescoperefset_d");
		tableNameMap.put(MRCM_ATRRIBUTE_RANGE_FILE_HEADER + DELTA, "mrcmattributerangerefset_d");
		tableNameMap.put(MRCM_DOMAIN_FILE_HEADER + DELTA, "mrcmdomainrefset_d");
		tableNameMap.put(DESCRIPTION_TYPE_FILE_HEADER + DELTA, "descriptiontyperefset_d");
		tableNameMap.put(ATTRIBUTE_VALUE_MAP_FILE_HEADER + DELTA, "attributevaluemap_d");
		tableNameMap.put(EXTENDED_ASSOCIATION_FILE_HEADER + DELTA, "extendedassociation_d");
		tableNameMap.put(IDENTIFIER_FILE_HEADER + DELTA, "identifier_d");
		tableNameMap.put(COMPONENT_ANNOTATION_FILE_HEADER + DELTA, "componentannotationstringvaluerefset_d");
		tableNameMap.put(MEMBER_ANNOTATION_FILE_HEADER + DELTA, "memberannotationstringvaluerefset_d");
		
		// Full
		tableNameMap.put(CONCEPT_FILE_HEADER + FULL, "concept_f");
		tableNameMap.put(DESCRIPTION_FILE_HEADER + FULL, "description_f");
		tableNameMap.put(ASSOCIATION_REFERENCE_FILE_HEADER+ FULL, "associationrefset_f");
		tableNameMap.put(ATTRIBUTE_VALUE_FILE_HEADER + FULL, "attributevaluerefset_f");
		tableNameMap.put(COMPLEX_MAP_FILE_HEADER + FULL, "complexmaprefset_f");
		tableNameMap.put(EXTENDED_MAP_FILE_HEADER + FULL, "extendedmaprefset_f");
		tableNameMap.put(LANGUAGE_FILE_HEADER + FULL, "langrefset_f");
		tableNameMap.put(RELATIONSHIP_FILE_HEADER + FULL, "relationship_f");
		tableNameMap.put(RELATIONSHIP_CONCRETE_VALUES_FILE_HEADER + FULL, "relationship_concrete_values_f");
		tableNameMap.put(SIMPLE_MAP_FILE_HEADER + FULL, "simplemaprefset_f");
		tableNameMap.put(SIMPLE_FILE_HEADER + FULL, "simplerefset_f");
		tableNameMap.put(STATED_RELATIONSHIP_FILE_HEADER + FULL, "stated_relationship_f");
		tableNameMap.put(TEXT_DEFINITION_FILE_HEADER + FULL, "textdefinition_f");
		tableNameMap.put(EXPRESSION_ASSOCIATION_FILE_HEADER + FULL, "expressionassociationrefset_f");
		tableNameMap.put(MAP_CORRELATION_ORIGIN_FILE_HEADER + FULL, "mapcorrelationoriginrefset_f");
		tableNameMap.put(MODULE_DEPENDENCY_FILE_HEADER + FULL, "moduledependencyrefset_f");
		tableNameMap.put(REFSET_DESCRIPTOR_FILE_HEADER + FULL, "refsetdescriptor_f");
		tableNameMap.put(OWL_EXPRESSION_FILE_HEADER + FULL, "owlexpressionrefset_f");
		tableNameMap.put(MRCM_ATTRIBUTE_DOMAIN_FILE_HEADER + FULL, "mrcmattributedomainrefset_f");
		tableNameMap.put(MRCM_MODULE_SCOPE_FILE_HEADER + FULL, "mrcmmodulescoperefset_f");
		tableNameMap.put(MRCM_ATRRIBUTE_RANGE_FILE_HEADER + FULL, "mrcmattributerangerefset_f");
		tableNameMap.put(MRCM_DOMAIN_FILE_HEADER + FULL, "mrcmdomainrefset_f");
		tableNameMap.put(DESCRIPTION_TYPE_FILE_HEADER + FULL, "descriptiontyperefset_f");
		tableNameMap.put(ATTRIBUTE_VALUE_MAP_FILE_HEADER + FULL, "attributevaluemap_f");
		tableNameMap.put(EXTENDED_ASSOCIATION_FILE_HEADER + FULL, "extendedassociation_f");
		tableNameMap.put(IDENTIFIER_FILE_HEADER + FULL, "identifier_f");
		tableNameMap.put(COMPONENT_ANNOTATION_FILE_HEADER + FULL, "componentannotationstringvaluerefset_f");
		tableNameMap.put(MEMBER_ANNOTATION_FILE_HEADER + FULL, "memberannotationstringvaluerefset_f");
		
		// Snapshot
		tableNameMap.put(CONCEPT_FILE_HEADER + SNAPSHOT, "concept_s");
		tableNameMap.put(DESCRIPTION_FILE_HEADER + SNAPSHOT, "description_s");
		tableNameMap.put(ASSOCIATION_REFERENCE_FILE_HEADER+ SNAPSHOT, "associationrefset_s");
		tableNameMap.put(ATTRIBUTE_VALUE_FILE_HEADER + SNAPSHOT, "attributevaluerefset_s");
		tableNameMap.put(COMPLEX_MAP_FILE_HEADER + SNAPSHOT, "complexmaprefset_s");
		tableNameMap.put(EXTENDED_MAP_FILE_HEADER + SNAPSHOT, "extendedmaprefset_s");
		tableNameMap.put(LANGUAGE_FILE_HEADER + SNAPSHOT, "langrefset_s");
		tableNameMap.put(RELATIONSHIP_FILE_HEADER + SNAPSHOT, "relationship_s");
		tableNameMap.put(RELATIONSHIP_CONCRETE_VALUES_FILE_HEADER + SNAPSHOT, "relationship_concrete_values_s");
		tableNameMap.put(SIMPLE_MAP_FILE_HEADER + SNAPSHOT, "simplemaprefset_s");
		tableNameMap.put(SIMPLE_FILE_HEADER + SNAPSHOT, "simplerefset_s");
		tableNameMap.put(STATED_RELATIONSHIP_FILE_HEADER + SNAPSHOT, "stated_relationship_s");
		tableNameMap.put(TEXT_DEFINITION_FILE_HEADER + SNAPSHOT, "textdefinition_s");
		tableNameMap.put(EXPRESSION_ASSOCIATION_FILE_HEADER + SNAPSHOT, "expressionassociationrefset_s");
		tableNameMap.put(MAP_CORRELATION_ORIGIN_FILE_HEADER + SNAPSHOT, "mapcorrelationoriginrefset_s");
		tableNameMap.put(MODULE_DEPENDENCY_FILE_HEADER + SNAPSHOT, "moduledependencyrefset_s");
		tableNameMap.put(REFSET_DESCRIPTOR_FILE_HEADER + SNAPSHOT, "refsetdescriptor_s");
		tableNameMap.put(OWL_EXPRESSION_FILE_HEADER + SNAPSHOT, "owlexpressionrefset_s");
		tableNameMap.put(MRCM_ATTRIBUTE_DOMAIN_FILE_HEADER + SNAPSHOT, "mrcmattributedomainrefset_s");
		tableNameMap.put(MRCM_MODULE_SCOPE_FILE_HEADER + SNAPSHOT, "mrcmmodulescoperefset_s");
		tableNameMap.put(MRCM_ATRRIBUTE_RANGE_FILE_HEADER + SNAPSHOT, "mrcmattributerangerefset_s");
		tableNameMap.put(MRCM_DOMAIN_FILE_HEADER + SNAPSHOT, "mrcmdomainrefset_s");
		tableNameMap.put(DESCRIPTION_TYPE_FILE_HEADER + SNAPSHOT, "descriptiontyperefset_s");
		tableNameMap.put(ATTRIBUTE_VALUE_MAP_FILE_HEADER + SNAPSHOT, "attributevaluemap_s");
		tableNameMap.put(EXTENDED_ASSOCIATION_FILE_HEADER + SNAPSHOT, "extendedassociation_s");
		tableNameMap.put(IDENTIFIER_FILE_HEADER + SNAPSHOT, "identifier_s");
		tableNameMap.put(COMPONENT_ANNOTATION_FILE_HEADER + SNAPSHOT, "componentannotationstringvaluerefset_s");
		tableNameMap.put(MEMBER_ANNOTATION_FILE_HEADER + SNAPSHOT, "memberannotationstringvaluerefset_s");
	}

	private RF2FileTableMapper () {
		// private constructor
	}


	public static String getLegacyTableName(final String filename) {
		final String fileName = filename.startsWith("x") ? filename.substring(1) : filename;
		for (final Map.Entry<String, String> entry : tableNameMap.entrySet()) {
			if (Pattern.compile(entry.getKey()).matcher(fileName).matches()) {
				return entry.getValue();
			}
		}
		return null;
	}
	
	public static Collection<String> getAllTableNames() {
		return tableNameMap.values();
	}
}
